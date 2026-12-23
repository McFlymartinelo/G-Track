"""Synchronisation vidéo ↔ télémétrie.

Principe : on construit une application affine (ou affine par morceaux si l'on
fournit plusieurs repères) entre le temps vidéo et le temps télémétrie.

    telemetry_t = f(video_t) + offset

* ``marker``   : f passe par (image du clap, TOP_SYNCHRO du log) — recommandé ;
* ``offset``   : f(video_t) = video_t, l'offset manuel fait tout ;
* ``metadata`` : utilise l'heure de création de la vidéo (UTC) et l'epoch de
  début de session, utile quand la caméra est bien à l'heure ;
* ``anchors``  : repères explicites (début/fin de session) pour corriger une
  dérive d'horloge caméra (interpolation linéaire par morceaux).

Le décalage manuel ``offset_s`` est toujours ajouté côté télémétrie : +0,10 s
affiche les données 100 ms plus tard, ce qui revient à « avancer » la vidéo.
"""

from __future__ import annotations

import bisect
from dataclasses import dataclass, field
from typing import Any

from .telemetry import TelemetrySession, parse_iso_epoch


@dataclass
class TimeMap:
    anchors: list[tuple[float, float]] = field(default_factory=list)
    mode: str = "offset"
    note: str = ""
    warnings: list[str] = field(default_factory=list)

    def __post_init__(self) -> None:
        self.anchors = sorted((float(v), float(t)) for v, t in self.anchors)
        deduped: list[tuple[float, float]] = []
        for v, t in self.anchors:
            if deduped and abs(deduped[-1][0] - v) < 1e-9:
                deduped[-1] = (v, t)
            else:
                deduped.append((v, t))
        self.anchors = deduped

    def to_telemetry(self, video_t: float) -> float:
        if not self.anchors:
            return video_t
        if len(self.anchors) == 1:
            v, t = self.anchors[0]
            return t + (video_t - v)

        xs = [a[0] for a in self.anchors]
        ys = [a[1] for a in self.anchors]

        if video_t <= xs[0]:
            slope = _segment_slope(xs[0], ys[0], xs[1], ys[1], clamp=True)
            return ys[0] + (video_t - xs[0]) * slope
        if video_t >= xs[-1]:
            slope = _segment_slope(xs[-2], ys[-2], xs[-1], ys[-1], clamp=True)
            return ys[-1] + (video_t - xs[-1]) * slope

        i = bisect.bisect_right(xs, video_t) - 1
        i = max(0, min(i, len(xs) - 2))
        # Entre deux repères, on honore exactement les ancres.
        slope = _segment_slope(xs[i], ys[i], xs[i + 1], ys[i + 1])
        return ys[i] + (video_t - xs[i]) * slope

    def to_video(self, telemetry_t: float) -> float:
        if not self.anchors:
            return telemetry_t
        # Inversion simple : on échantillonne la fonction directe, puis on
        # approxime localement. Les ancres sont peu nombreuses et régulières.
        if len(self.anchors) == 1:
            v, t = self.anchors[0]
            return v + (telemetry_t - t)
        video_times = [a[0] for a in self.anchors]
        tele_times = [a[1] for a in self.anchors]
        if telemetry_t <= tele_times[0]:
            slope = _segment_slope(tele_times[0], video_times[0], tele_times[1], video_times[1], clamp=True)
            return video_times[0] + (telemetry_t - tele_times[0]) * slope
        if telemetry_t >= tele_times[-1]:
            slope = _segment_slope(tele_times[-2], video_times[-2], tele_times[-1], video_times[-1], clamp=True)
            return video_times[-1] + (telemetry_t - tele_times[-1]) * slope
        i = bisect.bisect_right(tele_times, telemetry_t) - 1
        i = max(0, min(i, len(tele_times) - 2))
        slope = _segment_slope(tele_times[i], video_times[i], tele_times[i + 1], video_times[i + 1])
        return video_times[i] + (telemetry_t - tele_times[i]) * slope

    def describe(self) -> str:
        if not self.anchors:
            return "aucun repère"
        parts = [f"{v:.3f}s vidéo → {t:.3f}s télémétrie" for v, t in self.anchors]
        return " | ".join(parts)


def _segment_slope(x0: float, y0: float, x1: float, y1: float, *, clamp: bool = False) -> float:
    if x1 == x0:
        return 1.0
    slope = (y1 - y0) / (x1 - x0)
    if not clamp:
        return slope
    # En extrapolation seulement : une horloge caméra dérive de quelques ppm,
    # pas de 20 %. On évite qu'un mauvais repère ne rende tout le montage
    # incohérent, sans jamais fausser l'alignement entre deux repères.
    return max(0.90, min(1.10, slope))


def build_time_map(
    session: TelemetrySession,
    config: dict[str, Any],
    video_info: dict[str, Any] | None = None,
) -> TimeMap:
    sync = config.get("sync") or {}
    mode = str(sync.get("mode") or "marker").lower()
    offset = float(sync.get("offset_s") or 0.0)
    warnings: list[str] = []

    anchors_cfg = sync.get("anchors") or []
    anchors: list[tuple[float, float]] = []
    for item in anchors_cfg:
        try:
            if isinstance(item, dict):
                anchors.append((float(item["video_s"]), float(item["telemetry_s"])))
            else:
                anchors.append((float(item[0]), float(item[1])))
        except (TypeError, ValueError, KeyError, IndexError):
            warnings.append(f"ancre ignorée : {item!r}")

    if anchors:
        return TimeMap(
            [(v, t + offset) for v, t in anchors],
            mode="anchors",
            note="repères explicites + offset manuel",
            warnings=warnings,
        )

    if mode == "marker":
        label = str(sync.get("marker_label") or "TOP_SYNCHRO")
        markers = session.markers_for(label)
        if not markers:
            warnings.append(
                f"marqueur « {label} » absent du log : repli sur l'offset manuel."
            )
        else:
            video_marker = sync.get("video_marker_time")
            if isinstance(video_marker, (list, tuple)):
                video_times = [float(v) for v in video_marker]
            else:
                video_times = [float(video_marker or 0.0)]
            if len(video_times) == 1 and len(markers) > 1:
                # Un seul repère vidéo : on prend le premier marqueur du log.
                pass
            paired = min(len(video_times), len(markers))
            anchors = [
                (video_times[i], markers[i].t + offset) for i in range(paired)
            ]
            if paired < len(markers):
                warnings.append(
                    f"{len(markers) - paired} marqueur(s) sans image associée ignoré(s)."
                )
            return TimeMap(
                anchors,
                mode="marker",
                note=f"marqueur {label} → image vidéo {video_times[0]:.3f}s",
                warnings=warnings,
            )

    if mode == "metadata":
        creation = None
        if video_info:
            creation = video_info.get("creation_time")
        creation_epoch = parse_iso_epoch(creation) if creation else None
        start_epoch = session.start_epoch_ms
        if creation_epoch is not None and start_epoch is not None:
            tel0 = (start_epoch - creation_epoch) / 1000.0
            return TimeMap(
                [(0.0, tel0 + offset)],
                mode="metadata",
                note="heure de création vidéo ↔ epoch de session",
                warnings=warnings,
            )
        warnings.append(
            "métadonnées de création vidéo indisponibles : repli sur l'offset manuel."
        )

    return TimeMap(
        [(0.0, offset)],
        mode="offset",
        note="temps vidéo + offset manuel",
        warnings=warnings,
    )
