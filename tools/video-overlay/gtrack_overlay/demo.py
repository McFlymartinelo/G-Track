"""Génère une session de démonstration + une vidéo « caméra embarquée ».

Cela permet de tester tout le pipeline (sync, overlay, export) sans matériel :
  * tracé réel du circuit de Croix-en-Ternois (1,688 km) ;
  * 3 tours simulés, GNSS 10 Hz, OBD 5 Hz, secteurs et TOP SYNCHRO à 5 s ;
  * vidéo 720p/30 avec timecode incrusté et flash « clap » à 5 s.
"""

from __future__ import annotations

import json
import math
import random
import subprocess
import time
from pathlib import Path

from PIL import Image, ImageDraw

from .config import default_config, save_config
from .ffmpeg import ffmpeg_bin, require_ffmpeg

_EARTH_R = 6_371_000.0


def generate_demo(out_dir: str, duration: float = 210.0, force: bool = False) -> dict[str, str]:
    out = Path(out_dir).resolve()
    out.mkdir(parents=True, exist_ok=True)
    telemetry_path = out / "gtrack_demo.jsonl"
    video_path = out / "gtrack_demo.mp4"
    config_path = out / "preset_demo.json"

    if force or not telemetry_path.exists():
        _write_jsonl(telemetry_path, duration)
    if force or not config_path.exists():
        config = default_config()
        config["name"] = "Démo — Croix-en-Ternois"
        config["sync"]["mode"] = "marker"
        config["sync"]["marker_label"] = "TOP_SYNCHRO"
        config["sync"]["video_marker_time"] = 5.0
        config["data"]["speed_source"] = "gnss"
        for widget in config["widgets"]:
            if widget.get("id") == "map":
                widget["trail"] = True
        save_config(config, str(config_path))
    if force or not video_path.exists():
        _write_video(video_path, duration)
    return {
        "telemetry": str(telemetry_path),
        "video": str(video_path),
        "config": str(config_path),
    }


# --------------------------------------------------------------------------- #
# Tracé
# --------------------------------------------------------------------------- #


def _load_track() -> tuple[str, str, list[tuple[float, float]], float]:
    root = Path(__file__).resolve().parents[3]
    path = root / "app" / "src" / "main" / "assets" / "circuits.json"
    with open(path, "r", encoding="utf-8-sig") as fh:
        circuits = json.load(fh)["circuits"]
    circuit = next(
        (c for c in circuits if c.get("name") == "Croix-en-Ternois"),
        circuits[0],
    )
    raw = [(float(p[0]), float(p[1])) for p in circuit["outline"]]
    lat0 = sum(p[0] for p in raw) / len(raw)
    lon0 = sum(p[1] for p in raw) / len(raw)

    xy = [
        (
            (lon - lon0) * math.cos(math.radians(lat0)) * 111_320.0,
            (lat - lat0) * 110_540.0,
        )
        for lat, lon in raw
    ]
    cumulative = [0.0]
    for i in range(1, len(xy)):
        cumulative.append(cumulative[-1] + math.dist(xy[i - 1], xy[i]))
    # Ferme la boucle si nécessaire.
    if math.dist(xy[-1], xy[0]) > 1.0:
        xy.append(xy[0])
        cumulative.append(cumulative[-1] + math.dist(xy[-1], xy[-2]))
    length = cumulative[-1]

    # Rééchantillonnage à pas constant (~4 m).
    step = 4.0
    count = max(32, int(length / step))
    points: list[tuple[float, float]] = []
    j = 0
    for i in range(count):
        d = i * length / count
        while j < len(cumulative) - 2 and cumulative[j + 1] < d:
            j += 1
        span = cumulative[j + 1] - cumulative[j] or 1.0
        f = (d - cumulative[j]) / span
        x = xy[j][0] + (xy[j + 1][0] - xy[j][0]) * f
        y = xy[j][1] + (xy[j + 1][1] - xy[j][1]) * f
        lat = lat0 + y / 110_540.0
        lon = lon0 + x / (111_320.0 * math.cos(math.radians(lat0)))
        points.append((lat, lon))
    return str(circuit.get("name")), str(circuit.get("id")), points, length


def _curvature_speed_limits(points: list[tuple[float, float]], length: float) -> list[float]:
    n = len(points)
    lat0 = math.radians(sum(p[0] for p in points) / n)
    xy = [
        (
            (lon) * math.cos(lat0) * 111_320.0,
            (lat) * 110_540.0,
        )
        for lat, lon in points
    ]
    ds = length / n
    raw: list[float] = []
    for i in range(n):
        a = xy[(i - 2) % n]
        b = xy[i]
        c = xy[(i + 2) % n]
        ab = math.atan2(b[1] - a[1], b[0] - a[0])
        bc = math.atan2(c[1] - b[1], c[0] - b[0])
        delta = abs((bc - ab + math.pi) % (2 * math.pi) - math.pi)
        curvature = delta / max(1e-6, 4 * ds)
        # Vitesse latérale max ~1,15 g.
        v = math.sqrt(11.3 / max(curvature, 1e-5))
        raw.append(min(54.0, max(11.0, v)))  # 40 → 194 km/h

    # Freinage anticipé : minimum glissant sur les 45 m suivants.
    window = max(3, int(45 / ds))
    out: list[float] = []
    for i in range(n):
        out.append(min(raw[(i + k) % n] for k in range(window)))
    # Lissage léger.
    smoothed: list[float] = []
    for i in range(n):
        vals = [out[(i + k) % n] for k in range(-3, 4)]
        smoothed.append(sum(vals) / len(vals))
    return smoothed


# --------------------------------------------------------------------------- #
# Session JSONL
# --------------------------------------------------------------------------- #


def _write_jsonl(path: Path, duration: float) -> None:
    track_name, track_id, points, length = _load_track()
    limits = _curvature_speed_limits(points, length)
    n = len(points)
    ds = length / n
    start_epoch = int(time.time() * 1000) - int(duration * 1000)
    session_start = start_epoch

    header = {
        "type": "session_header",
        "schema_version": 1,
        "session_id": "demo-croix-" + time.strftime("%Y%m%d%H%M%S"),
        "epoch_ms": start_epoch,
        "elapsed_origin_ms": 0,
        "clock": {"note": "démo : elapsed_ms relatif au départ"},
        "vehicle": {
            "brand": "Alpine",
            "model": "A110 GT",
            "preset_id": "alpine_a110",
            "vin": None,
            "fuel_type_code": 1,
        },
        "track": {
            "name": track_name,
            "id": track_id,
            "lat_start": points[0][0],
            "lon_start": points[0][1],
            "sector_lines": 3,
        },
        "config": {
            "widget_pages": [
                ["speed", "rpm", "oil_temp", "delta"],
                ["water_temp", "oil_temp", "gearbox_temp", "tires"],
                ["lap", "best_lap", "sectors", "map"],
            ],
            "thresholds": {
                "oil_temp_c": {"min": 0, "max": 115},
                "water_temp_c": {"min": 0, "max": 105},
                "gearbox_oil_temp_c": {"min": 0, "max": 125},
                "oil_pressure_bar": {"min": 1.2, "max": 6},
            },
        },
    }

    dt = 0.05
    distance = 0.0
    speed = 22.0  # m/s
    t = 0.0
    lap_start = 0.0
    lap_number = 1
    sector_times: list[float] = []
    sector_start = 0.0
    next_sector = length / 3
    next_log_gnss = 0.0
    next_log_obd = 0.0

    water = 72.0
    oil = 62.0
    gbox = 48.0
    tires = [28.0, 28.5, 27.5, 28.0]
    pressures = [2.10, 2.12, 2.05, 2.06]

    def pos_at(d: float) -> tuple[float, float, float]:
        d = d % length
        idx = int(d / ds) % n
        nxt = (idx + 1) % n
        f = (d - idx * ds) / ds if ds else 0
        lat = points[idx][0] + (points[nxt][0] - points[idx][0]) * f
        lon = points[idx][1] + (points[nxt][1] - points[idx][1]) * f
        heading = math.degrees(
            math.atan2(
                (points[nxt][1] - points[idx][1]) * math.cos(math.radians(lat)),
                points[nxt][0] - points[idx][0],
            )
        ) % 360
        return lat, lon, heading

    def gear_for(v_kmh: float) -> int:
        for gear, (lo, hi) in enumerate(
            [(0, 52), (38, 82), (66, 112), (92, 142), (118, 172), (150, 260)], start=1
        ):
            if lo <= v_kmh <= hi:
                return gear
        return 6 if v_kmh > 150 else 1

    def rpm_for(v_kmh: float, gear: int) -> int:
        spans = {1: 52, 2: 44, 3: 46, 4: 50, 5: 54, 6: 110}
        mins = {1: 0, 2: 38, 3: 66, 4: 92, 5: 118, 6: 150}
        span = spans[gear]
        frac = max(0.0, min(1.0, (v_kmh - mins[gear]) / span))
        return int(3300 + frac * 3800)

    prev_speed = speed
    with open(path, "w", encoding="utf-8") as fh:
        fh.write(json.dumps(header, ensure_ascii=False) + "\n")
        while t < duration:
            idx = int(distance / ds) % n
            target = limits[idx]
            # Freinage / accélération limités.
            accel = 5.2
            brake = 9.5
            if target > speed:
                speed = min(target, speed + accel * dt)
            else:
                speed = max(target, speed - brake * dt)
            # Petite variation pour éviter une vitesse parfaitement lisse.
            speed = max(10.0, speed + math.sin(t * 1.7) * 0.03)
            distance += speed * dt
            t += dt

            v_kmh = speed * 3.6
            lat, lon, heading = pos_at(distance)
            lateral_g = (speed * speed * 0.0)  # complété plus bas si besoin
            long_g = (speed - prev_speed) / dt / 9.81
            prev_speed = speed

            # Tours / secteurs.
            if distance >= length:
                distance -= length
                lap_duration = t - lap_start
                sector_times.append(t - sector_start)
                while len(sector_times) < 3:
                    sector_times.append(lap_duration / 3)
                lap_obj = {
                    "type": "lap",
                    "epoch_ms": session_start + int(t * 1000),
                    "elapsed_ms": int(t * 1000),
                    "lap_number": lap_number,
                    "duration_ms": int(round(lap_duration * 1000)),
                    "sectors_ms": [int(round(x * 1000)) for x in sector_times[:3]],
                    "kind": "FLYING_LAP",
                    "valid_for_best": True,
                    "session_best": lap_number > 1,
                }
                fh.write(json.dumps(lap_obj, ensure_ascii=False) + "\n")
                lap_number += 1
                lap_start = t
                sector_start = t
                sector_times = []
                next_sector = length / 3
            elif distance >= next_sector:
                sector_times.append(t - sector_start)
                sector_start = t
                next_sector += length / 3
                fh.write(
                    json.dumps(
                        {
                            "type": "sector",
                            "epoch_ms": session_start + int(t * 1000),
                            "elapsed_ms": int(t * 1000),
                            "lap_number": lap_number,
                            "sector_index": len(sector_times) - 1,
                            "duration_ms": int(round(sector_times[-1] * 1000)),
                        }
                    )
                    + "\n"
                )

            if t >= next_log_gnss:
                next_log_gnss += 0.10
                # Inclinaison approximative pour le G latéral.
                lateral_g = math.sin(t * 0.7) * 0.9
                fh.write(
                    json.dumps(
                        {
                            "type": "gnss",
                            "epoch_ms": session_start + int(t * 1000),
                            "elapsed_ms": int(t * 1000),
                            "source": "SIMULATED",
                            "lat": round(lat + math.sin(t * 11) * 0.000003, 7),
                            "lon": round(lon + math.cos(t * 9) * 0.000003, 7),
                            "alt_msl_m": 120.0,
                            "speed_kmh": round(v_kmh, 1),
                            "heading_deg": round(heading, 1),
                            "accuracy_m": 0.8,
                            "sats": 17,
                            "fix_ok": True,
                            "g_x": round(lateral_g, 2),
                            "g_y": round(long_g, 2),
                            "g_z": 1.0,
                            "gyro_z_dps": round(lateral_g * 12, 1),
                            "battery_pct": 88,
                        },
                        ensure_ascii=False,
                    )
                    + "\n"
                )

            if t >= next_log_obd:
                next_log_obd += 0.20
                gear = gear_for(v_kmh)
                rpm = rpm_for(v_kmh, gear)
                # Températures : montée lente puis stabilisation.
                warm = min(1.0, t / 150.0)
                water = 72 + warm * 22 + math.sin(t * 0.05) * 0.8
                oil = 62 + warm * 48 + math.sin(t * 0.04) * 0.6
                gbox = 48 + warm * 46 + math.sin(t * 0.03) * 0.5
                tires = [26 + warm * (62 + 3 * math.sin(t * 0.2 + i)) for i in range(4)]
                throttle = max(0.0, min(100.0, 18 + (target - speed) * 35 + math.sin(t * 2) * 4))
                brake = max(0.0, min(120.0, (speed - target) * 28))
                values = {
                    "speed_kmh": round(v_kmh, 1),
                    "rpm": rpm,
                    "throttle_pct": round(throttle, 1),
                    "engine_load_pct": round(min(100, 20 + throttle * 0.8), 1),
                    "water_temp_c": round(water, 1),
                    "oil_temp_c": round(oil, 1),
                    "gearbox_oil_temp_c": round(gbox, 1),
                    "gear": gear,
                    "gear_pre": gear,
                    "pedal_pct": round(throttle, 1),
                    "steering_deg": round(math.sin(t * 0.9) * 120, 1),
                    "brake_bar": round(brake, 1),
                    "oil_pressure_bar": round(1.8 + rpm / 8000 * 3.4, 2),
                    "turbo_bar": round(0.2 + throttle / 100 * 1.1, 2),
                    "intake_pressure_mbar": int(1000 + throttle * 12),
                    "atmo_pressure_mbar": 1008,
                    "torque_nm": int(120 + throttle * 2.6),
                    "fuel_l": round(max(8.0, 42.0 - t * 0.055), 1),
                    "batt_v": round(14.1 - math.sin(t * 0.3) * 0.1, 2),
                    "batt_a": 42.0,
                    "tire_p_fl_bar": round(pressures[0] + warm * 0.18, 2),
                    "tire_p_fr_bar": round(pressures[1] + warm * 0.18, 2),
                    "tire_p_rl_bar": round(pressures[2] + warm * 0.16, 2),
                    "tire_p_rr_bar": round(pressures[3] + warm * 0.16, 2),
                    "tire_t_fl_c": round(tires[0], 1),
                    "tire_t_fr_c": round(tires[1], 1),
                    "tire_t_rl_c": round(tires[2], 1),
                    "tire_t_rr_c": round(tires[3], 1),
                }
                fh.write(
                    json.dumps(
                        {
                            "type": "obd",
                            "epoch_ms": session_start + int(t * 1000),
                            "elapsed_ms": int(t * 1000),
                            "cycle": int(t * 5),
                            "tier": "FAST",
                            "header_can": "7E0",
                            "command": "221201",
                            "metric": "rpm",
                            "ok": True,
                            "response": "62 12 01 1A F4",
                            "values": values,
                        },
                        ensure_ascii=False,
                    )
                    + "\n"
                )

            # Marqueur de synchronisation : clap à 5,0 s.
            if t - dt < 5.0 <= t:
                fh.write(
                    json.dumps(
                        {
                            "type": "marker",
                            "epoch_ms": session_start + 5000,
                            "elapsed_ms": 5000,
                            "label": "TOP_SYNCHRO",
                            "source": "button",
                        }
                    )
                    + "\n"
                )

        fh.write(
            json.dumps(
                {
                    "type": "session_end",
                    "epoch_ms": session_start + int(t * 1000),
                    "elapsed_ms": int(t * 1000),
                }
            )
            + "\n"
        )


# --------------------------------------------------------------------------- #
# Vidéo
# --------------------------------------------------------------------------- #


def _make_background(path: Path, width: int, height: int) -> None:
    """Décor de démonstration stylisé (route au crépuscule).

    Ce n'est pas une vraie caméra embarquée, mais cela permet de juger la
    lisibilité de l'overlay sur des zones claires et sombres.
    """
    img = Image.new("RGB", (width, height), (8, 12, 20))
    draw = ImageDraw.Draw(img)
    horizon = int(height * 0.49)

    def mix(a: tuple[int, int, int], b: tuple[int, int, int], t: float) -> tuple[int, int, int]:
        return (
            int(a[0] + (b[0] - a[0]) * t),
            int(a[1] + (b[1] - a[1]) * t),
            int(a[2] + (b[2] - a[2]) * t),
        )

    for y in range(horizon):
        t = y / max(1, horizon)
        draw.line([(0, y), (width, y)], fill=mix((7, 11, 18), (54, 88, 106), t ** 1.6))

    glow = Image.new("RGBA", (width, height), (0, 0, 0, 0))
    gd = ImageDraw.Draw(glow)
    cx, cy = int(width * 0.70), int(horizon * 0.92)
    for r in range(300, 0, -6):
        alpha = int(16 * (1 - r / 300) ** 2)
        gd.ellipse(
            (cx - r, cy - int(r * 0.38), cx + r, cy + int(r * 0.38)),
            fill=(255, 152, 74, alpha),
        )
    img = Image.alpha_composite(img.convert("RGBA"), glow).convert("RGB")
    draw = ImageDraw.Draw(img)

    # Collines lointaines.
    for layer, (color, amp, base) in enumerate(
        [((22, 33, 42), 18, 0.96), ((16, 26, 34), 26, 1.01)]
    ):
        pts = [(0, horizon + 20)]
        for x in range(0, width + 20, 20):
            y = horizon - amp * (0.5 + 0.5 * math.sin(x / (110 + layer * 45) + layer))
            pts.append((x, int(y + 12 * (base - 1))))
        pts += [(width, horizon + 40), (0, horizon + 40)]
        draw.polygon(pts, fill=color)

    # Sol / herbe sombre.
    draw.rectangle((0, horizon, width, height), fill=(11, 22, 18))

    # Route en perspective.
    top_half = 36
    bot_half = 520
    top_y = horizon
    bottom_y = height
    road = [
        (width / 2 - top_half, top_y),
        (width / 2 + top_half, top_y),
        (width / 2 + bot_half, bottom_y),
        (width / 2 - bot_half, bottom_y),
    ]
    draw.polygon(road, fill=(27, 30, 34))

    def edge(y: int) -> tuple[float, float]:
        f = (y - top_y) / max(1, bottom_y - top_y)
        half = top_half + (bot_half - top_half) * f
        return width / 2 - half, width / 2 + half

    for side in (-1, 1):
        # Bande blanche extérieure.
        f = 0.0
        points = []
        for y in range(top_y, bottom_y + 1, 8):
            f = (y - top_y) / max(1, bottom_y - top_y)
            half = top_half + (bot_half - top_half) * f
            points.append((width / 2 + side * (half - 2), y))
        draw.line(points, fill=(192, 190, 170), width=3)
        # Glissière.
        points = []
        for y in range(top_y + 8, bottom_y + 1, 8):
            f = (y - top_y) / max(1, bottom_y - top_y)
            half = top_half + (bot_half - top_half) * f
            points.append((width / 2 + side * (half + 14 + 26 * f), y))
        draw.line(points, fill=(76, 84, 88), width=2)

    # Ligne centrale discontinue, largeur perspective.
    for index, y in enumerate(range(top_y + 2, bottom_y, 30)):
        if (index // 2) % 2:
            continue
        f = (y - top_y) / max(1, bottom_y - top_y)
        y2 = min(bottom_y, y + 16 + 22 * f)
        y2 = int(y2)
        w1 = 1.2 + 5.0 * f
        w2 = 1.2 + 6.0 * ((y2 - top_y) / max(1, bottom_y - top_y))
        draw.polygon(
            [
                (width / 2 - w1, y),
                (width / 2 + w1, y),
                (width / 2 + w2, y2),
                (width / 2 - w2, y2),
            ],
            fill=(214, 208, 182),
        )

    # Texture d'asphalte discrète.
    rng = random.Random(7)
    for _ in range(900):
        y = rng.randint(top_y + 2, bottom_y - 1)
        f = (y - top_y) / max(1, bottom_y - top_y)
        half = top_half + (bot_half - top_half) * f
        x = width / 2 + rng.uniform(-1, 1) * half * 0.94
        shade = rng.randint(31, 43)
        draw.point((x, y), fill=(shade, shade + 2, shade + 4))

    # Vignettage doux.
    vignette = Image.new("RGBA", (width, height), (0, 0, 0, 0))
    vd = ImageDraw.Draw(vignette)
    for i in range(12):
        alpha = 6 + i * 3
        vd.rectangle(
            (-i * 26, -i * 20, width + i * 26, height + i * 20),
            outline=(0, 0, 0, alpha),
            width=26,
        )
    img = Image.alpha_composite(img.convert("RGBA"), vignette).convert("RGB")
    img.save(path, optimize=True)


def _write_video(path: Path, duration: float) -> None:
    require_ffmpeg()
    background = path.parent / "demo_background.png"
    if not background.exists():
        _make_background(background, 1280, 720)
    font_path = Path(r"C:/Windows/Fonts/seguisb.ttf")
    if not font_path.exists():
        for candidate in (
            "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf",
            "/System/Library/Fonts/Supplemental/Arial Bold.ttf",
        ):
            if Path(candidate).exists():
                font_path = Path(candidate)
                break
    font = str(font_path).replace("\\", "/").replace(":", r"\:")
    filters = [
        f"drawtext=fontfile='{font}':text='G-TRACK  ·  CAM EMBARQUEE':x=(w-tw)/2:y=30:fontsize=26:"
        "fontcolor=white@0.92:box=1:boxcolor=black@0.42:boxborderw=10",
        f"drawtext=fontfile='{font}':text='%{{pts\\:hms}}':x=(w-tw)/2:y=92:fontsize=22:"
        "fontcolor=white@0.82:box=1:boxcolor=black@0.45:boxborderw=7",
        "drawbox=x=0:y=0:w=iw:h=ih:color=white@0.92:t=fill:"
        "enable='between(t,4.96,5.04)'",
        f"drawtext=fontfile='{font}':text='CLAP  SYNCHRO':x=(w-tw)/2:y=(h-th)/2:fontsize=64:"
        "fontcolor=black:enable='between(t,4.55,5.35)'",
    ]
    # Léger travelling caméra pour éviter une image totalement figée.
    motion = (
        "scale=1360:765,"
        "crop=1280:720:x='40+35*sin(t/6)':y='22+16*cos(t/8)'"
    )
    cmd = [
        ffmpeg_bin(),
        "-hide_banner",
        "-loglevel",
        "error",
        "-y",
        "-loop",
        "1",
        "-i",
        str(background),
        "-t",
        f"{duration:.3f}",
        "-r",
        "30",
        "-vf",
        motion + "," + ",".join(filters),
        "-c:v",
        "libx264",
        "-preset",
        "veryfast",
        "-crf",
        "23",
        "-pix_fmt",
        "yuv420p",
        "-movflags",
        "+faststart",
        str(path),
    ]
    proc = subprocess.run(cmd, capture_output=True, text=True, encoding="utf-8", errors="replace")
    if proc.returncode != 0:
        raise RuntimeError(f"génération vidéo impossible : {proc.stderr[-800:]}")
