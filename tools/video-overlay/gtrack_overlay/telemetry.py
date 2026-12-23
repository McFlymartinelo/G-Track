"""Chargement et normalisation de la télémétrie G-Track.

Sources supportées :
  * JSONL G-Track (``gtrack_<date>.jsonl``) — source de référence ;
  * CSV « DashWare » produit par l'application Android ;
  * CSV RaceBox (colonnes Date/Time/Latitude/Longitude/Speed…).

Tous les temps sont ramenés en **secondes depuis le début de session**
(``elapsed_ms / 1000``). Les événements sont triés et dédupliqués, puis exposés
sous forme de séries temporelles échantillonnables avec interpolation.
"""

from __future__ import annotations

import bisect
import csv
import json
import math
import os
from dataclasses import dataclass, field
from datetime import datetime, timezone
from typing import Any, Iterable

import numpy as np

# --------------------------------------------------------------------------- #
# Séries temporelles
# --------------------------------------------------------------------------- #


@dataclass
class Sample:
    value: float | int | None
    age: float = 0.0
    stale: bool = False


class Series:
    """Série (t, valeur) triée, avec interpolation linéaire ou maintien.

    - ``step=True`` : valeur maintenue jusqu'au prochain échantillon (rapport,
      numéro de tour, état booléen…) ;
    - ``max_gap`` : au-delà de cet écart, on ne relie plus deux points par une
      droite (une donnée OBD peut manquer 3 s : on maintient la dernière valeur
      et on la marque « périmée »).
    """

    __slots__ = ("times", "values", "step", "max_gap", "stale_after")

    def __init__(
        self,
        pairs: Iterable[tuple[float, float | int]],
        *,
        step: bool = False,
        max_gap: float = 2.5,
        stale_after: float = 3.0,
    ) -> None:
        cleaned: list[tuple[float, float | int]] = []
        for t, v in pairs:
            if v is None:
                continue
            if isinstance(v, bool):
                v = 1 if v else 0
            if isinstance(v, (int, float)) and math.isfinite(float(v)):
                cleaned.append((float(t), v))
        cleaned.sort(key=lambda p: p[0])

        # Déduplication : à timestamp égal, le dernier échantillon gagne.
        deduped: list[tuple[float, float | int]] = []
        for t, v in cleaned:
            if deduped and abs(deduped[-1][0] - t) < 1e-9:
                deduped[-1] = (t, v)
            else:
                deduped.append((t, v))

        self.times = [p[0] for p in deduped]
        self.values = [p[1] for p in deduped]
        self.step = step
        self.max_gap = max_gap
        self.stale_after = stale_after

    def __len__(self) -> int:
        return len(self.times)

    @property
    def first_t(self) -> float | None:
        return self.times[0] if self.times else None

    @property
    def last_t(self) -> float | None:
        return self.times[-1] if self.times else None

    def sample(self, t: float) -> Sample:
        n = len(self.times)
        if n == 0:
            return Sample(None)
        if t < self.times[0]:
            return Sample(None)

        i = bisect.bisect_right(self.times, t) - 1
        if i < 0:
            return Sample(None)

        if i >= n - 1:
            age = t - self.times[-1]
            return Sample(self.values[-1], age, age > self.stale_after)

        t0, t1 = self.times[i], self.times[i + 1]
        v0, v1 = self.values[i], self.values[i + 1]

        if self.step:
            age = t - t0
            return Sample(v0, age, age > self.stale_after)

        dt = t1 - t0
        if dt <= 0.0 or dt > self.max_gap:
            age = t - t0
            return Sample(v0, age, age > self.stale_after)

        f = (t - t0) / dt
        return Sample(v0 + (v1 - v0) * f, 0.0, False)

    def nearest(self, t: float) -> Sample:
        """Valeur la plus proche (utile pour les rapports / états)."""
        if not self.times:
            return Sample(None)
        i = bisect.bisect_left(self.times, t)
        if i <= 0:
            j = 0
        elif i >= len(self.times):
            j = len(self.times) - 1
        else:
            j = i if abs(self.times[i] - t) < abs(self.times[i - 1] - t) else i - 1
        return Sample(self.values[j], abs(t - self.times[j]), False)

    def value_at(self, t: float) -> float | int | None:
        return self.sample(t).value


# --------------------------------------------------------------------------- #
# Modèle de session
# --------------------------------------------------------------------------- #


@dataclass
class LapInfo:
    number: int
    start_s: float
    end_s: float
    duration_s: float
    sectors: list[float | None] = field(default_factory=list)
    kind: str | None = None
    valid_for_best: bool = True
    session_best: bool = False


@dataclass
class MarkerInfo:
    label: str
    t: float
    epoch_ms: int | None = None


class TelemetrySession:
    """Session de télémétrie normalisée, indépendante du format d'entrée."""

    def __init__(self, path: str) -> None:
        self.path = os.path.abspath(path)
        self.meta: dict[str, Any] = {}
        self.records = 0
        self.warnings: list[str] = []

        self.start_epoch_ms: int | None = None
        self.end_epoch_ms: int | None = None

        self.markers: list[MarkerInfo] = []
        self.laps: list[LapInfo] = []
        self.sector_events: list[dict[str, Any]] = []

        self.channels: dict[str, Series] = {}
        self.gnss_t: np.ndarray = np.array([], dtype=float)
        self.gnss_lat: np.ndarray = np.array([], dtype=float)
        self.gnss_lon: np.ndarray = np.array([], dtype=float)
        self.gnss_speed: np.ndarray = np.array([], dtype=float)
        self.gnss_dist: np.ndarray = np.array([], dtype=float)

        self._raw: dict[str, list[tuple[float, float | int]]] = {}
        self._gnss_rows: list[dict[str, Any]] = []
        self._lap_rows: list[dict[str, Any]] = []
        self._marker_rows: list[dict[str, Any]] = []

        ext = os.path.splitext(path)[1].lower()
        if ext in (".jsonl", ".ndjson"):
            self._load_jsonl(path)
        elif ext == ".json":
            self._load_json(path)
        elif ext in (".csv", ".tsv", ".txt"):
            self._load_csv(path)
        else:
            # Tentative JSONL par défaut : les logs G-Track n'ont pas toujours
            # d'extension quand ils sont copiés depuis un téléphone.
            self._load_jsonl(path)

        self._finalize()

    # ------------------------------------------------------------------ #
    # Chargement
    # ------------------------------------------------------------------ #

    def _load_jsonl(self, path: str) -> None:
        with open(path, "r", encoding="utf-8-sig", errors="replace") as fh:
            for line_no, line in enumerate(fh, 1):
                line = line.strip()
                if not line:
                    continue
                try:
                    obj = json.loads(line)
                except json.JSONDecodeError:
                    if line_no <= 3:
                        self.warnings.append(f"ligne {line_no} JSON invalide ignorée")
                    continue
                if isinstance(obj, dict):
                    self._ingest_record(obj)

    def _load_json(self, path: str) -> None:
        with open(path, "r", encoding="utf-8-sig", errors="replace") as fh:
            obj = json.load(fh)
        if isinstance(obj, list):
            for rec in obj:
                if isinstance(rec, dict):
                    self._ingest_record(rec)
        elif isinstance(obj, dict):
            if "records" in obj and isinstance(obj["records"], list):
                self.meta = obj.get("meta", {}) or {}
                for rec in obj["records"]:
                    if isinstance(rec, dict):
                        self._ingest_record(rec)
            else:
                self._ingest_record(obj)
        else:
            raise ValueError(f"JSON non reconnu : {path}")

    def _load_csv(self, path: str) -> None:
        with open(path, "r", encoding="utf-8-sig", errors="replace", newline="") as fh:
            sample = fh.read(8192)
            fh.seek(0)
            try:
                dialect = csv.Sniffer().sniff(sample, delimiters=",;\t")
            except csv.Error:
                dialect = csv.excel
            reader = csv.DictReader(fh, dialect=dialect)
            rows = list(reader)

        if not rows:
            raise ValueError(f"CSV vide : {path}")

        headers = {h.strip().lower(): h for h in rows[0].keys() if h}
        alias = _csv_aliases(headers)

        # Origine temporelle : timestamp_ms (epoch) ou première ligne.
        epoch_values: list[float] = []
        if alias.get("timestamp"):
            for row in rows:
                v = _to_float(row.get(alias["timestamp"]))
                if v is not None:
                    epoch_values.append(v)
        origin_epoch = epoch_values[0] if epoch_values else None

        for idx, row in enumerate(rows):
            t: float | None = None
            if alias.get("elapsed"):
                ms = _to_float(row.get(alias["elapsed"]))
                if ms is not None:
                    t = ms / 1000.0 if ms > 1000 else ms
            if t is None and alias.get("timestamp"):
                ts = _to_float(row.get(alias["timestamp"]))
                if ts is not None:
                    if origin_epoch is None:
                        origin_epoch = ts
                    # epoch en ms ou en s
                    t = (ts - origin_epoch) / (1000.0 if ts > 1e11 else 1.0)
            if t is None:
                t = idx / 10.0

            values: dict[str, float] = {}
            for canonical, header in alias.items():
                if canonical in ("timestamp", "elapsed"):
                    continue
                v = _to_float(row.get(header))
                if v is not None:
                    values[canonical] = v

            # Champs dérivés éventuels du CSV DashWare.
            if "speed_kmh" in values:
                values.setdefault("speed_obd_kmh", values["speed_kmh"])
            if any(k in values for k in ("latitude", "longitude")):
                self._add_gnss_record(
                    {
                        "t": t,
                        "lat": values.get("latitude"),
                        "lon": values.get("longitude"),
                        "speed_kmh": values.get("speed_kmh"),
                        "heading_deg": values.get("heading_deg"),
                    }
                )
            self._add_channel_values(t, values)
            self.records += 1

        self.warnings.append(
            "CSV : pas d'événements de tour/marqueur ; utiliser le JSONL pour "
            "le chrono et TOP SYNCHRO."
        )

    def _ingest_record(self, obj: dict[str, Any]) -> None:
        rtype = str(obj.get("type", "")).lower()
        epoch = _to_int(obj.get("epoch_ms"))
        elapsed = _to_float(obj.get("elapsed_ms"))

        if rtype in ("session_header", "header", "meta"):
            self.meta = obj
            if epoch:
                self.start_epoch_ms = epoch
            return

        if rtype in ("session_end", "end"):
            if epoch:
                self.end_epoch_ms = epoch
            return

        t = self._event_time(elapsed, epoch)

        if rtype == "obd":
            values = obj.get("values") or {}
            if isinstance(values, dict):
                self._add_channel_values(t, values)
            self.records += 1
            return

        if rtype == "gnss":
            self._add_gnss_record(
                {
                    "t": t,
                    "lat": obj.get("lat"),
                    "lon": obj.get("lon"),
                    "speed_kmh": obj.get("speed_kmh"),
                    "heading_deg": obj.get("heading_deg"),
                    "altitude_m": obj.get("alt_msl_m"),
                    "g_x": obj.get("g_x"),
                    "g_y": obj.get("g_y"),
                    "sats": obj.get("sats"),
                    "fix_ok": obj.get("fix_ok"),
                }
            )
            self.records += 1
            return

        if rtype == "lap":
            self._lap_rows.append({"t": t, "obj": obj})
            return

        if rtype == "sector":
            self.sector_events.append(
                {
                    "t": t,
                    "lap_number": _to_int(obj.get("lap_number")),
                    "sector_index": _to_int(obj.get("sector_index")),
                    "duration_ms": _to_float(obj.get("duration_ms")),
                }
            )
            return

        if rtype == "marker":
            self._marker_rows.append(
                {
                    "label": str(obj.get("label") or "MARKER"),
                    "t": t,
                    "epoch_ms": epoch,
                }
            )
            return

        if rtype in ("track", "status"):
            return

        # Fichier plat éventuel : objet sans "type" mais avec des valeurs.
        values = obj.get("values")
        if isinstance(values, dict):
            self._add_channel_values(t, values)

    def _event_time(self, elapsed_ms: float | None, epoch_ms: int | None) -> float:
        if elapsed_ms is not None:
            if self.start_epoch_ms is None and epoch_ms:
                # Le header n'était pas encore lu : on ne peut pas convertir,
                # mais elapsed_ms est déjà relatif à la session.
                pass
            return max(0.0, elapsed_ms / 1000.0)
        if epoch_ms is not None:
            if self.start_epoch_ms is None:
                self.start_epoch_ms = epoch_ms
            return max(0.0, (epoch_ms - self.start_epoch_ms) / 1000.0)
        return 0.0

    def _add_channel_values(self, t: float, values: dict[str, Any]) -> None:
        for key, value in values.items():
            if value is None or isinstance(value, (dict, list)):
                continue
            if isinstance(value, bool):
                value = 1 if value else 0
            if isinstance(value, str):
                try:
                    value = float(value.replace(",", "."))
                except ValueError:
                    continue
            if isinstance(value, (int, float)):
                self._raw.setdefault(str(key), []).append((t, value))

    def _add_gnss_record(self, rec: dict[str, Any]) -> None:
        lat = _to_float(rec.get("lat"))
        lon = _to_float(rec.get("lon"))
        if lat is None or lon is None or abs(lat) < 1e-6 or abs(lon) < 1e-6:
            return
        t = float(rec.get("t", 0.0))
        self._gnss_rows.append(
            {
                "t": t,
                "lat": lat,
                "lon": lon,
                "speed_kmh": _to_float(rec.get("speed_kmh")),
                "heading_deg": _to_float(rec.get("heading_deg")),
                "altitude_m": _to_float(rec.get("altitude_m")),
                "g_x": _to_float(rec.get("g_x")),
                "g_y": _to_float(rec.get("g_y")),
                "sats": _to_float(rec.get("sats")),
                "fix_ok": 1 if rec.get("fix_ok") in (True, 1, "true") else 0,
            }
        )
        self._raw.setdefault("gnss_speed_kmh", []).append((t, rec["speed_kmh"] or 0.0))
        self._raw.setdefault("lat", []).append((t, lat))
        self._raw.setdefault("lon", []).append((t, lon))
        for src, dst in (
            ("heading_deg", "heading_deg"),
            ("altitude_m", "altitude_m"),
            ("g_x", "g_x"),
            ("g_y", "g_y"),
            ("sats", "sats"),
            ("fix_ok", "gnss_fix_ok"),
        ):
            if rec.get(src) is not None:
                self._raw.setdefault(dst, []).append((t, rec[src]))

    # ------------------------------------------------------------------ #
    # Finalisation
    # ------------------------------------------------------------------ #

    def _finalize(self) -> None:
        step_keys = {
            "gear",
            "gear_pre",
            "gnss_fix_ok",
            "sector_index",
        }
        for key, pairs in self._raw.items():
            self.channels[key] = Series(pairs, step=key in step_keys)

        # Le GNSS arrive à 25 Hz : une valeur de plus de 1,5 s est périmée.
        for key in ("gnss_speed_kmh", "lat", "lon", "heading_deg", "gnss_fix_ok"):
            series = self.channels.get(key)
            if series is not None:
                series.stale_after = 1.5

        # Un alias pratique : la vitesse OBD, distincte de la vitesse GNSS.
        if "speed_kmh" in self.channels and "speed_obd_kmh" not in self.channels:
            self.channels["speed_obd_kmh"] = self.channels["speed_kmh"]

        self.markers = sorted(
            [MarkerInfo(r["label"], float(r["t"]), r.get("epoch_ms")) for r in self._marker_rows],
            key=lambda m: m.t,
        )

        self._build_gnss_arrays()
        self._build_laps()

        # Bornes de session.
        if self.start_epoch_ms is None:
            for rec in self._gnss_rows:
                if rec.get("epoch_ms"):
                    self.start_epoch_ms = rec["epoch_ms"]
                    break
        if self.meta:
            h = self.meta
            self.start_epoch_ms = _to_int(h.get("epoch_ms")) or self.start_epoch_ms
            vehicle = h.get("vehicle") or {}
            track = h.get("track") or {}
            self.meta = {**h, "vehicle": vehicle, "track": track}

    def _build_gnss_arrays(self) -> None:
        rows = sorted(self._gnss_rows, key=lambda r: r["t"])
        deduped: list[dict[str, Any]] = []
        for row in rows:
            if deduped and abs(row["t"] - deduped[-1]["t"]) < 1e-9:
                deduped[-1] = row
            else:
                deduped.append(row)

        self._gnss_rows = deduped
        n = len(deduped)
        self.gnss_t = np.fromiter((r["t"] for r in deduped), dtype=float, count=n)
        self.gnss_lat = np.fromiter((r["lat"] for r in deduped), dtype=float, count=n)
        self.gnss_lon = np.fromiter((r["lon"] for r in deduped), dtype=float, count=n)

        speeds = np.zeros(n, dtype=float)
        dist = np.zeros(n, dtype=float)
        for i, row in enumerate(deduped):
            speeds[i] = row["speed_kmh"] or 0.0
            if i == 0:
                continue
            dt = float(self.gnss_t[i] - self.gnss_t[i - 1])
            if dt <= 0 or dt > 5.0:
                dt = 0.0
            # Intégration de la vitesse (plus stable que le bruit lat/lon).
            v0 = speeds[i - 1] / 3.6
            v1 = speeds[i] / 3.6
            d = (v0 + v1) * 0.5 * dt
            # Garde-fou : une voiture ne parcourt pas 200 m en 100 ms.
            if d > 200:
                d = 0.0
            dist[i] = dist[i - 1] + d

        self.gnss_speed = speeds
        self.gnss_dist = dist

    def _build_laps(self) -> None:
        laps: list[LapInfo] = []
        for row in sorted(self._lap_rows, key=lambda r: r["t"]):
            obj = row["obj"]
            end = float(row["t"])
            duration = _to_float(obj.get("duration_ms"))
            if duration is None or duration <= 0:
                continue
            duration_s = duration / 1000.0
            start = max(0.0, end - duration_s)

            sectors: list[float | None] = []
            raw_sectors = obj.get("sectors_ms")
            if isinstance(raw_sectors, list):
                sectors = []
                for x in raw_sectors:
                    value = _to_float(x)
                    # Les secteurs non renseignés sont souvent à 0 dans le log.
                    sectors.append(value / 1000.0 if value and value > 0 else None)
            # Complète avec les événements SECTOR (si présents et plus récents).
            for ev in self.sector_events:
                if ev.get("lap_number") != _to_int(obj.get("lap_number")):
                    continue
                idx = ev.get("sector_index")
                dur = ev.get("duration_ms")
                if idx is None or dur is None:
                    continue
                idx = int(idx)
                while len(sectors) <= idx:
                    sectors.append(None)
                sectors[idx] = dur / 1000.0

            kind = obj.get("kind")
            valid = obj.get("valid_for_best")
            if valid is None:
                valid = duration_s >= 15.0

            laps.append(
                LapInfo(
                    number=_to_int(obj.get("lap_number")) or (len(laps) + 1),
                    start_s=start,
                    end_s=end,
                    duration_s=duration_s,
                    sectors=sectors,
                    kind=str(kind) if kind else None,
                    valid_for_best=bool(valid),
                    session_best=bool(obj.get("session_best", False)),
                )
            )

        # Déduplique uniquement les événements strictement redondants. Un même
        # numéro peut réapparaître si l'app a réinitialisé le compteur ; on ne
        # veut pas perdre ces tours.
        unique: dict[tuple[int, int], LapInfo] = {}
        for lap in laps:
            key = (lap.number, int(round(lap.end_s * 1000)))
            prev = unique.get(key)
            if prev is None or lap.duration_s > prev.duration_s:
                unique[key] = lap
        self.laps = sorted(unique.values(), key=lambda lap: lap.start_s)

    # ------------------------------------------------------------------ #
    # Accesseurs
    # ------------------------------------------------------------------ #

    @property
    def duration(self) -> float:
        candidates = [s.last_t or 0.0 for s in self.channels.values()]
        if self.laps:
            candidates.append(self.laps[-1].end_s)
        if self.markers:
            candidates.append(self.markers[-1].t)
        return max(candidates or [0.0])

    @property
    def vehicle(self) -> str:
        v = (self.meta.get("vehicle") or {}) if self.meta else {}
        brand = str(v.get("brand") or "").strip()
        model = str(v.get("model") or "").strip()
        if brand or model:
            return " ".join(x for x in (brand, model) if x)
        return ""

    @property
    def track_name(self) -> str:
        t = (self.meta.get("track") or {}) if self.meta else {}
        return str(t.get("name") or "Circuit")

    @property
    def track_id(self) -> str | None:
        t = (self.meta.get("track") or {}) if self.meta else {}
        value = t.get("id")
        return str(value) if value else None

    def channel(self, key: str) -> Series | None:
        return self.channels.get(key)

    def value(self, key: str, t: float) -> float | int | None:
        s = self.channels.get(key)
        return s.value_at(t) if s else None

    def marker(self, label: str | None = None) -> MarkerInfo | None:
        if not self.markers:
            return None
        if label:
            for m in self.markers:
                if m.label.upper() == label.upper():
                    return m
            # Tolérance : "TOP SYNCHRO" / "TOP_SYNCHRO"
            norm = label.upper().replace(" ", "_")
            for m in self.markers:
                if m.label.upper().replace(" ", "_") == norm:
                    return m
            return None
        return self.markers[0]

    def markers_for(self, label: str | None = None) -> list[MarkerInfo]:
        if not label:
            return list(self.markers)
        norm = label.upper().replace(" ", "_")
        return [m for m in self.markers if m.label.upper().replace(" ", "_") == norm]

    def summary(self) -> dict[str, Any]:
        best = min((l.duration_s for l in self.laps if l.valid_for_best), default=None)
        return {
            "path": self.path,
            "records": self.records,
            "duration_s": self.duration,
            "start_epoch_ms": self.start_epoch_ms,
            "track": self.track_name,
            "track_id": self.track_id,
            "vehicle": self.vehicle,
            "laps": len(self.laps),
            "best_lap_s": best,
            "markers": [{"label": m.label, "t": m.t} for m in self.markers],
            "gnss_samples": len(self.gnss_t),
            "channels": sorted(self.channels),
            "warnings": self.warnings,
        }


# --------------------------------------------------------------------------- #
# Helpers
# --------------------------------------------------------------------------- #


def _to_float(value: Any) -> float | None:
    if value is None or value == "":
        return None
    if isinstance(value, bool):
        return 1.0 if value else 0.0
    try:
        f = float(str(value).replace(",", ".").strip())
    except (TypeError, ValueError):
        return None
    return f if math.isfinite(f) else None


def _to_int(value: Any) -> int | None:
    f = _to_float(value)
    return int(f) if f is not None else None


def _csv_aliases(headers: dict[str, str]) -> dict[str, str]:
    """Associe les colonnes connues à des clés normalisées."""
    alias: dict[str, str] = {}
    mapping = {
        "timestamp": ("timestamp_ms", "timestamp", "epoch_ms", "time_ms", "date_time"),
        "elapsed": ("elapsed_ms", "elapsed", "session_ms", "time"),
        "speed_kmh": ("speed_kmh", "speed", "gps_speed", "ground_speed"),
        "rpm": ("rpm", "engine_rpm"),
        "water_temp_c": ("water_temp_c", "coolant_temp_c", "water_temp"),
        "oil_temp_c": ("oil_temp_c", "oil_temp"),
        "gearbox_oil_temp_c": ("gearbox_oil_temp_c", "gear_oil_temp_c"),
        "oil_pressure_bar": ("oil_pressure_bar", "oil_press"),
        "throttle_pct": ("throttle_pct", "throttle"),
        "pedal_pct": ("pedal_pct", "accelerator_pct"),
        "brake_bar": ("brake_bar", "brake_pressure_bar"),
        "gear": ("gear",),
        "latitude": ("latitude", "lat"),
        "longitude": ("longitude", "lon", "lng"),
        "heading_deg": ("heading_deg", "heading", "course"),
        "g_x": ("g_x", "gforcex", "g_force_x", "lat_g"),
        "g_y": ("g_y", "gforcey", "g_force_y", "long_g"),
        "lap_time_ms": ("lap_time_ms", "lap_time"),
        "delta_chrono_ms": ("delta_chrono_ms", "delta"),
        "tire_p_fl_bar": ("tire_p_fl_bar", "tpms_fl"),
        "tire_p_fr_bar": ("tire_p_fr_bar", "tpms_fr"),
        "tire_p_rl_bar": ("tire_p_rl_bar", "tpms_rl"),
        "tire_p_rr_bar": ("tire_p_rr_bar", "tpms_rr"),
    }
    for canonical, choices in mapping.items():
        for choice in choices:
            if choice in headers:
                alias[canonical] = headers[choice]
                break
    return alias


def parse_iso_epoch(value: str) -> int | None:
    """Utilisé pour les métadonnées vidéo (ffprobe creation_time)."""
    value = value.strip().replace("Z", "+00:00")
    try:
        dt = datetime.fromisoformat(value)
    except ValueError:
        return None
    if dt.tzinfo is None:
        dt = dt.replace(tzinfo=timezone.utc)
    return int(dt.timestamp() * 1000)
