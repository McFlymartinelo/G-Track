"""Ligne de temps vidéo : synchronisation, valeurs interpolées, chrono, delta.

Le rendu ne manipule jamais directement les fichiers : il appelle
``Timeline.frame(video_t)`` et lit des valeurs déjà résolues (vitesse, RPM,
tour courant, delta, position…).
"""

from __future__ import annotations

import json
import math
import os
import unicodedata
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any

import numpy as np

from .sync import TimeMap, build_time_map
from .telemetry import Sample, TelemetrySession


# --------------------------------------------------------------------------- #
# Etat du chrono à un instant donné
# --------------------------------------------------------------------------- #


@dataclass
class LapState:
    number: int | None = None
    total: int = 0
    current_s: float | None = None
    last_s: float | None = None
    best_s: float | None = None
    delta_s: float | None = None
    kind: str | None = None
    sectors: list[float | None] = field(default_factory=list)
    best_sectors: list[float | None] = field(default_factory=list)
    progress: float | None = None
    completed: int = 0


@dataclass
class RefProfile:
    lap_number: int
    duration_s: float
    lap_distance_m: float
    progress: np.ndarray
    time_s: np.ndarray


class FrameData:
    """Valeurs résolues pour une image vidéo."""

    def __init__(self, timeline: "Timeline", video_t: float, telemetry_t: float) -> None:
        self.timeline = timeline
        self.video_t = video_t
        self.telemetry_t = telemetry_t
        self._cache: dict[str, Sample] = {}
        self.lap = timeline.lap_state(telemetry_t)
        self.position: tuple[float, float] | None = timeline.position_at(telemetry_t)

    # -- canaux bruts -------------------------------------------------- #

    def channel(self, key: str) -> Sample:
        if key in self._cache:
            return self._cache[key]
        series = self.timeline.session.channels.get(key)
        sample = series.sample(self.telemetry_t) if series else Sample(None)
        self._cache[key] = sample
        return sample

    def value(self, key: str) -> float | int | None:
        # Grandeurs dérivées du chrono.
        if key in ("speed_kmh", "speed"):
            return self.speed_kmh
        if key in ("lap_time", "lap_time_s"):
            return self.lap.current_s
        if key == "lap_time_ms":
            return self.lap.current_s * 1000 if self.lap.current_s is not None else None
        if key == "best_lap":
            return self.lap.best_s
        if key == "best_lap_ms":
            return self.lap.best_s * 1000 if self.lap.best_s is not None else None
        if key == "last_lap":
            return self.lap.last_s
        if key == "delta":
            if self.lap.delta_s is not None:
                return self.lap.delta_s
            ms = self.channel("delta_chrono_ms").value
            return ms / 1000.0 if ms is not None else None
        if key == "lap_number":
            if self.lap.number is not None:
                return self.lap.number
            return self.channel("lap_number").value
        if key == "lap_total":
            return self.lap.total or None
        if key == "lap_progress":
            return self.lap.progress
        if key == "sector_1":
            return self._sector(0)
        if key == "sector_2":
            return self._sector(1)
        if key == "sector_3":
            return self._sector(2)
        if key == "best_sector_1":
            return self._best_sector(0)
        if key == "best_sector_2":
            return self._best_sector(1)
        if key == "best_sector_3":
            return self._best_sector(2)
        return self.channel(key).value

    def sample(self, key: str) -> Sample:
        if key in ("speed_kmh", "speed"):
            return self._speed_sample
        value = self.value(key)
        return Sample(value)

    def is_stale(self, key: str) -> bool:
        if key in ("speed_kmh", "speed"):
            return self._speed_sample.stale
        s = self.channel(key)
        return s.stale

    # -- vitesse ------------------------------------------------------- #

    @property
    def _speed_sample(self) -> Sample:
        if "_speed" in self._cache:
            return self._cache["_speed"]
        source = str((self.timeline.config.get("data") or {}).get("speed_source", "auto"))
        obd_series = (
            self.timeline.session.channels.get("speed_obd_kmh")
            or self.timeline.session.channels.get("speed_kmh")
        )
        gnss_series = self.timeline.session.channels.get("gnss_speed_kmh")
        obd = obd_series.sample(self.telemetry_t) if obd_series else Sample(None)
        gnss = gnss_series.sample(self.telemetry_t) if gnss_series else Sample(None)

        fix_series = self.timeline.session.channels.get("gnss_fix_ok")
        fix = fix_series.sample(self.telemetry_t) if fix_series else Sample(None)
        gnss_valid = gnss.value is not None and not gnss.stale
        if fix.value is not None and not fix.stale and float(fix.value) < 0.5:
            gnss_valid = False

        if source == "gnss":
            chosen = gnss
        elif source == "obd":
            chosen = obd
        elif gnss_valid:
            chosen = gnss
        elif obd.value is not None:
            chosen = obd
        else:
            chosen = gnss
        self._cache["_speed"] = chosen
        return chosen

    @property
    def speed_kmh(self) -> float | None:
        v = self._speed_sample.value
        return float(v) if v is not None else None

    # -- secteurs ------------------------------------------------------ #

    def _sector(self, index: int) -> float | None:
        if index < len(self.lap.sectors):
            return self.lap.sectors[index]
        return None

    def _best_sector(self, index: int) -> float | None:
        if index < len(self.lap.best_sectors):
            return self.lap.best_sectors[index]
        return None


# --------------------------------------------------------------------------- #
# Timeline
# --------------------------------------------------------------------------- #


class Timeline:
    def __init__(
        self,
        session: TelemetrySession,
        config: dict[str, Any],
        video_info: dict[str, Any] | None = None,
        circuits_path: str | None = None,
    ) -> None:
        self.session = session
        self.config = config
        self.video_info = video_info or {}
        self.time_map: TimeMap = build_time_map(session, config, video_info)

        # Durée avant de considérer une valeur comme périmée. Le GNSS garde sa
        # propre fenêtre courte (1,5 s) pour ne pas masquer une perte de fix.
        try:
            stale_after = float((config.get("data") or {}).get("stale_after_s", 3.0))
        except (TypeError, ValueError):
            stale_after = 3.0
        for key, series in session.channels.items():
            if key in ("gnss_speed_kmh", "lat", "lon", "heading_deg", "gnss_fix_ok"):
                series.stale_after = min(1.5, stale_after)
            else:
                series.stale_after = stale_after
        self.duration = float(
            self.video_info.get("duration") or session.duration or 0.0
        )

        self._lap_profiles: dict[int, RefProfile] = {}
        self._build_lap_profiles()

        self.track_points, self.track_source = load_track_points(
            session, circuits_path or _default_circuits_path()
        )

        # Trace GPS complète (downsample) pour l'option « trail » de la carte.
        self.trace_t = session.gnss_t
        self.trace_lat = session.gnss_lat
        self.trace_lon = session.gnss_lon

    # ------------------------------------------------------------------ #
    # Échantillonnage
    # ------------------------------------------------------------------ #

    def frame(self, video_t: float) -> FrameData:
        video_t = max(0.0, float(video_t))
        tel_t = self.time_map.to_telemetry(video_t)
        return FrameData(self, video_t, tel_t)

    def position_at(self, t: float) -> tuple[float, float] | None:
        s = self.session
        if len(s.gnss_t) == 0:
            return None
        if t <= s.gnss_t[0]:
            return float(s.gnss_lat[0]), float(s.gnss_lon[0])
        if t >= s.gnss_t[-1]:
            return float(s.gnss_lat[-1]), float(s.gnss_lon[-1])
        lat = float(np.interp(t, s.gnss_t, s.gnss_lat))
        lon = float(np.interp(t, s.gnss_t, s.gnss_lon))
        return lat, lon

    def distance_at(self, t: float) -> float | None:
        s = self.session
        if len(s.gnss_t) < 2:
            return None
        return float(np.interp(t, s.gnss_t, s.gnss_dist))

    def trace_slice(self, t: float, max_points: int = 500) -> list[tuple[float, float]]:
        """Portion de trace GPS déjà parcourue, sous-échantillonnée."""
        s = self.session
        if len(s.gnss_t) < 2:
            return []
        idx = int(np.searchsorted(s.gnss_t, t, side="right"))
        idx = max(0, min(idx, len(s.gnss_t)))
        if idx < 2:
            return []
        step = max(1, idx // max_points)
        points = [
            (float(s.gnss_lat[i]), float(s.gnss_lon[i]))
            for i in range(0, idx, step)
        ]
        last = self.position_at(t)
        if last and (not points or points[-1] != last):
            points.append(last)
        return points

    # ------------------------------------------------------------------ #
    # Chrono
    # ------------------------------------------------------------------ #

    def lap_state(self, t: float) -> LapState:
        laps = self.session.laps
        state = LapState(total=len(laps))
        if not laps:
            return state

        current: Any = None
        current_start: float | None = None
        for lap in laps:
            if lap.start_s <= t <= lap.end_s:
                current = lap
                current_start = lap.start_s
                break

        if current is None:
            # Avant le premier tour, ou entre deux tours (voie des stands).
            if t < laps[0].start_s:
                current = None
                current_start = None
            else:
                prev = None
                for lap in laps:
                    if lap.end_s <= t:
                        prev = lap
                    else:
                        break
                if prev is not None:
                    current_start = prev.end_s
                    # Numéro du tour en cours : le suivant.
                    state.number = prev.number + 1
                    state.current_s = max(0.0, t - prev.end_s)
                    state.kind = "IN_LAP" if prev.kind == "IN_LAP" else None
        if current is not None:
            state.number = current.number
            state.current_s = max(0.0, t - current.start_s)
            state.kind = current.kind
            state.sectors = self._visible_sectors(current, t)

        completed = [lap for lap in laps if lap.end_s <= t + 1e-6]
        state.completed = len(completed)
        if completed:
            state.last_s = completed[-1].duration_s
            eligible = [lap for lap in completed if lap.valid_for_best]
            if eligible:
                state.best_s = min(lap.duration_s for lap in eligible)
            for idx in range(3):
                values = [
                    lap.sectors[idx]
                    for lap in completed
                    if idx < len(lap.sectors) and lap.sectors[idx] is not None
                ]
                state.best_sectors.append(min(values) if values else None)

        # Delta vs meilleur tour, à progression de distance égale.
        if state.current_s is not None and current_start is not None:
            delta, progress = self._delta_at(t, current_start, completed)
            state.delta_s = delta
            state.progress = progress

        return state

    def _visible_sectors(self, lap: Any, t: float) -> list[float | None]:
        if not lap.sectors:
            return []
        out: list[float | None] = []
        cumulative = lap.start_s
        for value in lap.sectors:
            if value is None:
                out.append(None)
                continue
            cumulative += value
            out.append(value if t + 1e-6 >= cumulative else None)
        return out

    # ------------------------------------------------------------------ #
    # Delta par profil de distance
    # ------------------------------------------------------------------ #

    def _build_lap_profiles(self) -> None:
        s = self.session
        if len(s.gnss_t) < 10 or len(s.gnss_dist) < 10:
            return
        for lap in s.laps:
            mask = (s.gnss_t >= lap.start_s) & (s.gnss_t <= lap.end_s)
            if int(mask.sum()) < 8:
                continue
            d0 = float(np.interp(lap.start_s, s.gnss_t, s.gnss_dist))
            d1 = float(np.interp(lap.end_s, s.gnss_t, s.gnss_dist))
            lap_dist = d1 - d0
            if lap_dist < 100 or lap.duration_s <= 0:
                continue
            progress = (s.gnss_dist[mask] - d0) / lap_dist
            times = s.gnss_t[mask] - lap.start_s
            # Progression strictement croissante (bruit GPS, arrêts).
            keep = np.concatenate(([True], np.diff(progress) > 1e-6))
            progress = progress[keep]
            times = times[keep]
            progress = np.clip(progress, 0.0, 1.0)
            if len(progress) < 3:
                continue
            # Points de départ/arrivée exacts.
            if progress[0] > 0:
                progress = np.insert(progress, 0, 0.0)
                times = np.insert(times, 0, 0.0)
            if progress[-1] < 1:
                progress = np.append(progress, 1.0)
                times = np.append(times, lap.duration_s)
            self._lap_profiles[lap.number] = RefProfile(
                lap_number=lap.number,
                duration_s=lap.duration_s,
                lap_distance_m=lap_dist,
                progress=progress,
                time_s=times,
            )

    def _delta_at(
        self, t: float, current_start: float, completed: list[Any]
    ) -> tuple[float | None, float | None]:
        # Référence = meilleur tour éligible terminé avant le tour courant.
        candidates = [
            lap
            for lap in completed
            if lap.valid_for_best
            and lap.end_s <= current_start + 1e-3
            and lap.number in self._lap_profiles
        ]
        if not candidates:
            return None, None
        ref_lap = min(candidates, key=lambda lap: lap.duration_s)
        ref = self._lap_profiles[ref_lap.number]

        d_start = self.distance_at(current_start)
        d_now = self.distance_at(t)
        if d_start is None or d_now is None:
            return None, None
        travelled = d_now - d_start
        if travelled < 0 or ref.lap_distance_m <= 0:
            return None, None
        progress = travelled / ref.lap_distance_m
        if progress > 1.08:
            return None, None
        ref_time = float(np.interp(progress, ref.progress, ref.time_s))
        current_time = max(0.0, t - current_start)
        return current_time - ref_time, min(progress, 1.0)


# --------------------------------------------------------------------------- #
# Circuit / tracé
# --------------------------------------------------------------------------- #


def _default_circuits_path() -> str:
    root = Path(__file__).resolve().parents[3]
    return str(root / "app" / "src" / "main" / "assets" / "circuits.json")


def _norm(value: str) -> str:
    value = unicodedata.normalize("NFKD", value)
    value = "".join(c for c in value if not unicodedata.combining(c))
    return " ".join(value.lower().replace("_", " ").split())


def load_track_points(
    session: TelemetrySession, circuits_path: str
) -> tuple[list[tuple[float, float]], str]:
    """Retourne le tracé du circuit (ou la trace GPS de session)."""
    circuit = None
    if circuits_path and os.path.exists(circuits_path):
        try:
            with open(circuits_path, "r", encoding="utf-8-sig") as fh:
                data = json.load(fh)
            circuits = data.get("circuits") if isinstance(data, dict) else data
            if isinstance(circuits, list):
                circuit = _match_circuit(
                    circuits, session.track_id, session.track_name
                )
        except (OSError, json.JSONDecodeError):
            circuit = None

    if circuit and circuit.get("outline"):
        outline = [
            (float(p[0]), float(p[1]))
            for p in circuit["outline"]
            if isinstance(p, (list, tuple)) and len(p) >= 2
        ]
        if len(outline) >= 2:
            return outline, f"circuit:{circuit.get('name', '')}"

    # Repli : trace GPS de la session (downsample à ~1500 points).
    s = session
    if len(s.gnss_t) >= 2:
        step = max(1, len(s.gnss_t) // 1500)
        pts = [
            (float(s.gnss_lat[i]), float(s.gnss_lon[i]))
            for i in range(0, len(s.gnss_t), step)
        ]
        return pts, "session-gps"
    return [], "none"


def _match_circuit(
    circuits: list[Any], track_id: str | None, track_name: str
) -> dict[str, Any] | None:
    if track_id:
        for circuit in circuits:
            if isinstance(circuit, dict) and circuit.get("id") == track_id:
                return circuit
    wanted = _norm(track_name)
    if not wanted or wanted in {"circuit", "track", "session", "circuit inconnu"}:
        return None
    best = None
    best_score = 0
    for circuit in circuits:
        if not isinstance(circuit, dict):
            continue
        name = _norm(str(circuit.get("name") or circuit.get("venue") or ""))
        if not name:
            continue
        if name == wanted:
            return circuit
        if wanted in name or name in wanted:
            score = min(len(name), len(wanted))
            if score > best_score:
                best_score = score
                best = circuit
    return best


def fmt_lap(seconds: float | None, *, always_minutes: bool = True) -> str:
    if seconds is None or not math.isfinite(seconds):
        return "—"
    seconds = max(0.0, seconds)
    minutes = int(seconds // 60)
    rest = seconds - minutes * 60
    if minutes or always_minutes:
        return f"{minutes}:{rest:06.3f}"
    return f"{rest:.3f}"


def fmt_delta(seconds: float | None) -> str:
    if seconds is None or not math.isfinite(seconds):
        return "—"
    sign = "+" if seconds >= 0 else "−"
    return f"{sign}{abs(seconds):.3f}"
