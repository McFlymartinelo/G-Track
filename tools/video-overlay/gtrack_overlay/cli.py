"""CLI ``gtrack-overlay`` : info, still, preview, export, ui."""

from __future__ import annotations

import argparse
import os
import sys
import tempfile
import time
from typing import Any

from PIL import Image

# Console Windows : évite les UnicodeEncodeError sur « → », « °C », « é »…
for _stream in (sys.stdout, sys.stderr):
    try:
        _stream.reconfigure(encoding="utf-8", errors="replace")  # type: ignore[attr-defined]
    except Exception:
        pass

from .config import (
    load_config,
    merge_header_thresholds,
    save_config,
    default_config,
)
from .ffmpeg import (
    FFmpegError,
    choose_encoder,
    extract_frame,
    probe_video,
    render_video,
    require_ffmpeg,
    resolve_fps,
    resolve_output_size,
)
from .render import Renderer
from .telemetry import TelemetrySession
from .timeline import Timeline, fmt_lap


# --------------------------------------------------------------------------- #
# Arguments communs
# --------------------------------------------------------------------------- #


def _common_parser() -> argparse.ArgumentParser:
    p = argparse.ArgumentParser(add_help=False)
    p.add_argument("-t", "--telemetry", help="log JSONL ou CSV G-Track")
    p.add_argument("-v", "--video", help="vidéo source MP4/MOV")
    p.add_argument("-c", "--config", help="preset overlay JSON/YAML")
    p.add_argument("--circuits", help="catalogue circuits.json")
    p.add_argument("--sync-mode", choices=["marker", "offset", "metadata", "anchors"])
    p.add_argument("--marker-label", default=None)
    p.add_argument("--video-marker", type=float, default=None, help="temps vidéo du clap (s)")
    p.add_argument("--offset", type=float, default=None, help="décalage manuel (s)")
    p.add_argument(
        "--anchor",
        action="append",
        default=None,
        metavar="VIDEO=TEL",
        help="repère explicite, ex. 12.4=48.2 (répétable)",
    )
    p.add_argument("--width", type=int)
    p.add_argument("--height", type=int)
    p.add_argument("--fps", type=float)
    p.add_argument("--encoder", default=None)
    p.add_argument("--quality", type=int, default=None)
    p.add_argument("--debug", action="store_true", help="bandeau de contrôle vidéo/télémétrie")
    p.add_argument("--quiet", action="store_true")
    return p


def _load_session(args: argparse.Namespace) -> TelemetrySession:
    if not args.telemetry:
        raise SystemExit("--telemetry est requis")
    if not os.path.exists(args.telemetry):
        raise SystemExit(f"fichier introuvable : {args.telemetry}")
    return TelemetrySession(args.telemetry)


def _load_config_and_apply(
    args: argparse.Namespace, session: TelemetrySession
) -> dict[str, Any]:
    config = load_config(args.config)
    config = merge_header_thresholds(config, session.meta)

    if args.sync_mode:
        config["sync"]["mode"] = args.sync_mode
    if args.marker_label is not None:
        config["sync"]["marker_label"] = args.marker_label
    if args.video_marker is not None:
        config["sync"]["video_marker_time"] = args.video_marker
    if args.offset is not None:
        config["sync"]["offset_s"] = args.offset
    if args.anchor:
        anchors = []
        for item in args.anchor:
            try:
                v, t = item.split("=", 1)
                anchors.append([float(v), float(t)])
            except ValueError:
                raise SystemExit(f"ancre invalide : {item} (format VIDEO=TEL)")
        config["sync"]["anchors"] = anchors
        config["sync"]["mode"] = "anchors"

    video_cfg = config.setdefault("video", {})
    if args.width:
        video_cfg["width"] = args.width
    if args.height:
        video_cfg["height"] = args.height
    if args.fps:
        video_cfg["fps"] = args.fps
    if args.encoder:
        video_cfg["encoder"] = args.encoder
    if args.quality is not None:
        video_cfg["quality"] = args.quality
    return config


def _make_timeline(
    args: argparse.Namespace, session: TelemetrySession, config: dict[str, Any]
) -> tuple[Timeline, Renderer, dict[str, Any]]:
    video_info: dict[str, Any] = {}
    if args.video:
        if not os.path.exists(args.video):
            raise SystemExit(f"vidéo introuvable : {args.video}")
        video_info = probe_video(args.video)
    timeline = Timeline(session, config, video_info, args.circuits)
    renderer = Renderer(config)
    renderer.set_debug(bool(args.debug))
    return timeline, renderer, video_info


def _print_sync(timeline: Timeline) -> None:
    tm = timeline.time_map
    print(f"  Sync     : {tm.mode} — {tm.note}")
    print(f"  Repères  : {tm.describe()}")
    for warning in tm.warnings:
        print(f"  ⚠ {warning}")


def _progress_printer(label: str):
    last = [-1.0]

    def cb(fraction: float, index: int, total: int) -> None:
        pct = fraction * 100
        if pct - last[0] >= 5 or pct >= 100:
            last[0] = pct
            bar = "#" * int(pct / 4)
            sys.stdout.write(f"\r  {label} {pct:5.1f}% [{bar:<25}] {index}/{total}")
            sys.stdout.flush()
            if pct >= 100:
                sys.stdout.write("\n")
                sys.stdout.flush()

    return cb


# --------------------------------------------------------------------------- #
# Commandes
# --------------------------------------------------------------------------- #


def cmd_info(args: argparse.Namespace) -> int:
    session = _load_session(args)
    config = _load_config_and_apply(args, session)
    summary = session.summary()
    print(f"Session    : {summary['path']}")
    print(f"Véhicule   : {summary['vehicle'] or '—'}")
    print(f"Circuit    : {summary['track']} ({summary['track_id'] or 'sans id'})")
    print(f"Durée      : {_fmt_duration(summary['duration_s'])}")
    print(f"Échantillons: {summary['records']} événements, {summary['gnss_samples']} fixes GNSS")
    print(f"Nombre tours: {summary['laps']}")
    if summary["best_lap_s"]:
        print(f"Meilleur   : {fmt_lap(summary['best_lap_s'])}")
    if summary["markers"]:
        print("Marqueurs  :")
        for marker in summary["markers"]:
            print(f"  - {marker['label']:<16} télémétrie {marker['t']:.3f}s")
    if session.laps:
        print("Détail tours:")
        for lap in session.laps:
            kind = f" [{lap.kind}]" if lap.kind else ""
            print(
                f"  - tour {lap.number:>2} : {fmt_lap(lap.duration_s)}"
                f"  ({lap.start_s:.2f}s → {lap.end_s:.2f}s){kind}"
            )
    channels = summary["channels"]
    print("Canaux     : " + ", ".join(channels[:24]) + ("…" if len(channels) > 24 else ""))
    if args.video:
        info = probe_video(args.video)
        print(
            f"Vidéo      : {info['display_width']}×{info['display_height']} @ "
            f"{info['fps']:.3f} fps, {_fmt_duration(info['duration'])}"
            + (" + audio" if info["has_audio"] else "")
        )
        timeline = Timeline(session, config, info, args.circuits)
        _print_sync(timeline)
    else:
        timeline = Timeline(session, config, {}, args.circuits)
        _print_sync(timeline)
    for warning in session.warnings:
        print(f"⚠ {warning}")
    return 0


def cmd_markers(args: argparse.Namespace) -> int:
    session = _load_session(args)
    if not session.markers:
        print("Aucun marqueur dans ce log.")
        return 1
    print("Marqueurs du log (temps télémétrie) :")
    for i, marker in enumerate(session.markers):
        print(f"  [{i}] {marker.label:<20} {marker.t:10.3f}s  epoch={marker.epoch_ms}")
    print("\nExemple :")
    first = session.markers[0]
    print(
        f"  python -m gtrack_overlay export -t {args.telemetry} -v VIDEO.mp4 "
        f"--sync-mode marker --video-marker 12.5   # 12.5 = image du clap\n"
        f"  (marqueur {first.label} à {first.t:.3f}s dans la télémétrie)"
    )
    return 0


def cmd_still(args: argparse.Namespace) -> int:
    session = _load_session(args)
    config = _load_config_and_apply(args, session)
    if not args.video:
        raise SystemExit("--video est requis pour un export d'image")
    timeline, renderer, video_info = _make_timeline(args, session, config)
    at = float(args.at or 0.0)
    width, height = resolve_output_size(video_info, config)
    if args.width or args.height:
        width = args.width or width
        height = args.height or height

    with tempfile.TemporaryDirectory(prefix="gtrack_still_") as tmp:
        base_path = os.path.join(tmp, "frame.png")
        extract_frame(args.video, at, base_path)
        base = Image.open(base_path).convert("RGBA")
        if base.size != (width, height):
            base = base.resize((width, height))
        overlay, _ = renderer.render(timeline.frame(at), width, height)
        out = Image.alpha_composite(base, overlay)
        out_path = args.out or f"still_{at:.3f}.png"
        os.makedirs(os.path.dirname(os.path.abspath(out_path)), exist_ok=True)
        out.save(out_path)
    tel_t = timeline.time_map.to_telemetry(at)
    print(f"Image      : {os.path.abspath(out_path)} ({width}×{height})")
    print(f"Temps vidéo: {at:.3f}s → télémétrie {tel_t:.3f}s")
    _print_sync(timeline)
    return 0


def cmd_preview(args: argparse.Namespace) -> int:
    session = _load_session(args)
    config = _load_config_and_apply(args, session)
    if not args.video:
        raise SystemExit("--video est requis pour une prévisualisation")
    timeline, renderer, video_info = _make_timeline(args, session, config)

    src_w, src_h = resolve_output_size(video_info, config)
    scale = float(args.scale or 0.5)
    width = max(2, int(round(src_w * scale / 2) * 2))
    height = max(2, int(round(src_h * scale / 2) * 2))

    start = args.start
    if start is None:
        marker = session.marker(config["sync"].get("marker_label", "TOP_SYNCHRO"))
        vm = config["sync"].get("video_marker_time")
        if marker and isinstance(vm, (int, float)):
            start = max(0.0, float(vm) - 2.0)
        else:
            start = 0.0
    duration = float(args.duration or 8.0)

    out = args.out or "preview.mp4"
    print(f"Preview    : {out}  {width}×{height} @ {resolve_fps(video_info, config):.3f} fps")
    print(f"Extrait    : {start:.2f}s → {start + duration:.2f}s (vidéo)")
    _print_sync(timeline)
    require_ffmpeg()
    try:
        result = render_video(
            args.video,
            out,
            timeline,
            renderer,
            start=start,
            duration=duration,
            width=width,
            height=height,
            encoder="libx264",
            quality=23,
            preset="veryfast",
            audio="aac",
            progress=None if args.quiet else _progress_printer("Rendu"),
            quiet=args.quiet,
            debug=not args.no_debug,
        )
    except FFmpegError as exc:
        print(f"\n❌ {exc}")
        return 2
    print(
        f"✅ {result['path']} — {result['frames']} images, "
        f"{_fmt_duration(result['duration'])}"
    )
    return 0


def cmd_export(args: argparse.Namespace) -> int:
    session = _load_session(args)
    config = _load_config_and_apply(args, session)
    if not args.video:
        raise SystemExit("--video est requis pour l'export")
    timeline, renderer, video_info = _make_timeline(args, session, config)

    out = args.out
    if not out:
        base, _ext = os.path.splitext(args.video)
        out = base + "_overlay.mp4"
    width, height = resolve_output_size(video_info, config)
    fps = resolve_fps(video_info, config)
    encoder = choose_encoder((config.get("video") or {}).get("encoder", "auto"))

    print(f"Export     : {out}")
    print(f"Résolution : {width}×{height} @ {fps:.3f} fps — encodeur {encoder}")
    start = float(args.start or 0.0)
    duration = args.duration
    _print_sync(timeline)
    require_ffmpeg()
    started = time.time()
    try:
        result = render_video(
            args.video,
            out,
            timeline,
            renderer,
            start=start,
            duration=duration,
            width=width,
            height=height,
            fps=fps,
            progress=None if args.quiet else _progress_printer("Encodage"),
            quiet=args.quiet,
            debug=bool(args.debug),
        )
    except FFmpegError as exc:
        print(f"\n❌ {exc}")
        return 2
    elapsed = time.time() - started
    print(
        f"✅ {result['path']} — {result['frames']} images, "
        f"{_fmt_duration(result['duration'])}, {elapsed:.1f}s"
    )
    return 0


def cmd_ui(args: argparse.Namespace) -> int:
    from .ui import run_server

    session = _load_session(args)
    config = _load_config_and_apply(args, session)
    if not args.video:
        raise SystemExit("--video est requis pour l'interface de prévisualisation")
    return run_server(
        session=session,
        config=config,
        config_path=args.config,
        video_path=args.video,
        circuits_path=args.circuits,
        host=args.host,
        port=args.port,
        open_browser=not args.no_browser,
    )


def cmd_init(args: argparse.Namespace) -> int:
    path = args.out or "preset.json"
    save_config(default_config(), path)
    print(f"Preset écrit : {os.path.abspath(path)}")
    print("Ouvrez-le, ajustez les widgets, puis :")
    print("  python -m gtrack_overlay ui -t session.jsonl -v video.mp4 -c preset.json")
    return 0


def cmd_demo(args: argparse.Namespace) -> int:
    from .demo import generate_demo

    out_dir = args.out or os.path.join(os.getcwd(), "demo_out")
    result = generate_demo(out_dir, duration=args.duration, force=args.force)
    print(f"Log     : {result['telemetry']}")
    print(f"Vidéo   : {result['video']}")
    print(f"Preset  : {result['config']}")
    if not args.no_render:
        print("\nRendu d'exemple :")
        ns = argparse.Namespace(
            telemetry=result["telemetry"],
            video=result["video"],
            config=result["config"],
            circuits=None,
            sync_mode=None,
            marker_label=None,
            video_marker=None,
            offset=None,
            anchor=None,
            width=None,
            height=None,
            fps=None,
            encoder="libx264",
            quality=None,
            debug=False,
            quiet=True,
            start=0.0,
            duration=12.0,
            out=os.path.join(out_dir, "demo_overlay.mp4"),
            scale=1.0,
            no_debug=False,
        )
        return cmd_export(ns)
    return 0


def _fmt_duration(seconds: float) -> str:
    seconds = float(seconds or 0)
    m = int(seconds // 60)
    s = seconds - m * 60
    if m:
        return f"{m} min {s:04.1f} s"
    return f"{s:.1f} s"


# --------------------------------------------------------------------------- #
# Entrée
# --------------------------------------------------------------------------- #


def build_parser() -> argparse.ArgumentParser:
    common = _common_parser()
    parser = argparse.ArgumentParser(
        prog="gtrack-overlay",
        description="Incruste la télémétrie G-Track dans une vidéo embarquée.",
    )
    parser.add_argument("--version", action="version", version="gtrack-overlay 0.1.0")
    sub = parser.add_subparsers(dest="command", required=True)

    p_info = sub.add_parser("info", parents=[common], help="résumé du log et de la synchro")
    p_info.set_defaults(func=cmd_info)

    p_mark = sub.add_parser("markers", parents=[common], help="liste les marqueurs du log")
    p_mark.set_defaults(func=cmd_markers)

    p_still = sub.add_parser("still", parents=[common], help="exporte une image PNG à un instant vidéo")
    p_still.add_argument("--at", type=float, default=0.0, help="temps vidéo (s)")
    p_still.add_argument("--out", default=None)
    p_still.set_defaults(func=cmd_still)

    p_prev = sub.add_parser("preview", parents=[common], help="extrait vidéo rapide avec overlay")
    p_prev.add_argument("--start", type=float, default=None)
    p_prev.add_argument("--duration", type=float, default=8.0)
    p_prev.add_argument("--scale", type=float, default=0.5)
    p_prev.add_argument("--out", default="preview.mp4")
    p_prev.add_argument("--no-debug", action="store_true")
    p_prev.set_defaults(func=cmd_preview)

    p_exp = sub.add_parser("export", parents=[common], help="rendu final")
    p_exp.add_argument("--start", type=float, default=0.0)
    p_exp.add_argument("--duration", type=float, default=None)
    p_exp.add_argument("--out", default=None)
    p_exp.set_defaults(func=cmd_export)

    p_ui = sub.add_parser("ui", parents=[common], help="interface locale de réglage/synchro")
    p_ui.add_argument("--host", default="127.0.0.1")
    p_ui.add_argument("--port", type=int, default=8765)
    p_ui.add_argument("--no-browser", action="store_true")
    p_ui.set_defaults(func=cmd_ui)

    p_init = sub.add_parser("init", help="écrit un preset par défaut")
    p_init.add_argument("--out", default="preset.json")
    p_init.set_defaults(func=cmd_init)

    p_demo = sub.add_parser("demo", help="génère une session + vidéo de démonstration")
    p_demo.add_argument("--out", default=None)
    p_demo.add_argument("--duration", type=float, default=180.0)
    p_demo.add_argument("--force", action="store_true")
    p_demo.add_argument("--no-render", action="store_true")
    p_demo.set_defaults(func=cmd_demo)

    return parser


def main(argv: list[str] | None = None) -> int:
    parser = build_parser()
    args = parser.parse_args(argv)
    if args.command == "demo":
        return args.func(args)
    return args.func(args)


if __name__ == "__main__":
    raise SystemExit(main())
