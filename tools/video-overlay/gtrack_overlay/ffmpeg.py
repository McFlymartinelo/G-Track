"""Entrées/sorties vidéo : ffprobe, encodage FFmpeg, accélération matérielle."""

from __future__ import annotations

import json
import math
import os
import shutil
import subprocess
import threading
from fractions import Fraction
from typing import Any, Callable

from .timeline import Timeline


class FFmpegError(RuntimeError):
    pass


def ffmpeg_bin() -> str:
    return os.environ.get("FFMPEG_BIN") or "ffmpeg"


def ffprobe_bin() -> str:
    return os.environ.get("FFPROBE_BIN") or "ffprobe"


def require_ffmpeg() -> None:
    if shutil.which(ffmpeg_bin()) is None:
        raise FFmpegError(
            "FFmpeg introuvable. Installez-le (winget install Gyan.FFmpeg) ou "
            "définissez FFMPEG_BIN."
        )


def probe_video(path: str) -> dict[str, Any]:
    require_ffmpeg()
    cmd = [
        ffprobe_bin(),
        "-v",
        "error",
        "-show_streams",
        "-show_format",
        "-of",
        "json",
        path,
    ]
    proc = subprocess.run(cmd, capture_output=True, text=True, encoding="utf-8", errors="replace")
    if proc.returncode != 0:
        raise FFmpegError(f"ffprobe a échoué : {proc.stderr.strip()}")
    data = json.loads(proc.stdout or "{}")

    streams = data.get("streams") or []
    video = next((s for s in streams if s.get("codec_type") == "video"), None)
    audio = next((s for s in streams if s.get("codec_type") == "audio"), None)
    if video is None:
        raise FFmpegError(f"Aucun flux vidéo dans {path}")

    width = int(video.get("width") or 0)
    height = int(video.get("height") or 0)

    rotation = 0
    for side in video.get("side_data_list") or []:
        if "rotation" in side:
            try:
                rotation = int(float(side["rotation"]))
            except (TypeError, ValueError):
                rotation = 0
    if not rotation:
        tags = video.get("tags") or {}
        try:
            rotation = int(float(tags.get("rotate", 0)))
        except (TypeError, ValueError):
            rotation = 0
    rotation %= 360
    display_width, display_height = width, height
    if rotation in (90, 270):
        display_width, display_height = height, width

    fps = _parse_rate(video.get("avg_frame_rate")) or _parse_rate(video.get("r_frame_rate")) or 30.0

    fmt = data.get("format") or {}
    duration = _to_float(fmt.get("duration")) or _to_float(video.get("duration")) or 0.0
    creation = (fmt.get("tags") or {}).get("creation_time") or (video.get("tags") or {}).get(
        "creation_time"
    )

    return {
        "path": os.path.abspath(path),
        "width": width,
        "height": height,
        "display_width": display_width,
        "display_height": display_height,
        "rotation": rotation,
        "fps": fps,
        "duration": duration,
        "creation_time": creation,
        "has_audio": audio is not None,
        "audio_codec": (audio or {}).get("codec_name"),
        "video_codec": video.get("codec_name"),
        "nb_frames": _to_int(video.get("nb_frames")),
        "bit_rate": _to_int(fmt.get("bit_rate")),
    }


def _parse_rate(value: Any) -> float | None:
    if not value or value == "N/A":
        return None
    try:
        if "/" in str(value):
            frac = Fraction(str(value))
            if frac.denominator == 0:
                return None
            return float(frac)
        return float(value)
    except (ValueError, ZeroDivisionError):
        return None


def _to_float(value: Any) -> float | None:
    try:
        return float(value)
    except (TypeError, ValueError):
        return None


def _to_int(value: Any) -> int | None:
    try:
        return int(value)
    except (TypeError, ValueError):
        return None


# --------------------------------------------------------------------------- #
# Choix de l'encodeur
# --------------------------------------------------------------------------- #

_ENCODER_CACHE: dict[str, bool] = {}


def _available_encoders() -> set[str]:
    try:
        proc = subprocess.run(
            [ffmpeg_bin(), "-hide_banner", "-encoders"],
            capture_output=True,
            text=True,
            encoding="utf-8",
            errors="replace",
        )
    except OSError:
        return set()
    names = set()
    for line in (proc.stdout or "").splitlines():
        parts = line.split()
        if len(parts) >= 2 and parts[0].startswith("V"):
            names.add(parts[1])
    return names


def _encoder_works(name: str) -> bool:
    if name in _ENCODER_CACHE:
        return _ENCODER_CACHE[name]
    if name == "libx264":
        _ENCODER_CACHE[name] = True
        return True
    try:
        proc = subprocess.run(
            [
                ffmpeg_bin(),
                "-hide_banner",
                "-loglevel",
                "error",
                "-f",
                "lavfi",
                "-i",
                "color=c=black:s=128x128:d=0.05:r=10",
                "-frames:v",
                "1",
                "-c:v",
                name,
                "-f",
                "null",
                "-",
            ],
            capture_output=True,
            timeout=15,
        )
        ok = proc.returncode == 0
    except (OSError, subprocess.TimeoutExpired):
        ok = False
    _ENCODER_CACHE[name] = ok
    return ok


def choose_encoder(requested: str = "auto") -> str:
    encoders = _available_encoders()
    if requested and requested != "auto":
        return requested
    for name in ("h264_nvenc", "h264_qsv", "h264_amf", "h264_videotoolbox"):
        if name in encoders and _encoder_works(name):
            return name
    return "libx264"


def encoder_args(name: str, quality: int, preset: str) -> list[str]:
    q = str(int(quality))
    if name == "h264_nvenc":
        return [
            "-c:v",
            name,
            "-preset",
            "p5" if preset in ("medium", "slow") else "p4",
            "-tune",
            "hq",
            "-rc",
            "vbr",
            "-cq",
            q,
            "-b:v",
            "0",
            "-pix_fmt",
            "yuv420p",
        ]
    if name == "h264_qsv":
        return [
            "-c:v",
            name,
            "-preset",
            "medium",
            "-global_quality",
            q,
            "-look_ahead",
            "0",
            "-pix_fmt",
            "yuv420p",
        ]
    if name == "h264_amf":
        return [
            "-c:v",
            name,
            "-quality",
            "balanced",
            "-rc",
            "cqp",
            "-qp_i",
            q,
            "-qp_p",
            str(int(quality) + 2),
            "-pix_fmt",
            "yuv420p",
        ]
    if name == "h264_videotoolbox":
        return ["-c:v", name, "-b:v", "14M", "-pix_fmt", "yuv420p"]
    # libx264 et repli
    return [
        "-c:v",
        "libx264",
        "-preset",
        preset if preset in ("ultrafast", "veryfast", "fast", "medium", "slow") else "medium",
        "-crf",
        q,
        "-pix_fmt",
        "yuv420p",
    ]


# --------------------------------------------------------------------------- #
# Rendu
# --------------------------------------------------------------------------- #


def resolve_output_size(
    video_info: dict[str, Any], config: dict[str, Any]
) -> tuple[int, int]:
    vcfg = config.get("video") or {}
    src_w = int(video_info.get("display_width") or video_info.get("width") or 1920)
    src_h = int(video_info.get("display_height") or video_info.get("height") or 1080)
    width = vcfg.get("width")
    height = vcfg.get("height")
    if width and not height:
        height = round(src_h * float(width) / src_w)
    elif height and not width:
        width = round(src_w * float(height) / src_h)
    width = int(width or src_w)
    height = int(height or src_h)
    # H.264 4:2:0 impose des dimensions paires.
    width -= width % 2
    height -= height % 2
    return max(2, width), max(2, height)


def resolve_fps(video_info: dict[str, Any], config: dict[str, Any]) -> float:
    fps = (config.get("video") or {}).get("fps") or video_info.get("fps") or 30.0
    try:
        fps = float(fps)
    except (TypeError, ValueError):
        fps = 30.0
    return max(1.0, min(fps, 240.0))


def render_video(
    video_path: str,
    out_path: str,
    timeline: Timeline,
    renderer: Any,
    *,
    start: float = 0.0,
    duration: float | None = None,
    width: int | None = None,
    height: int | None = None,
    fps: float | None = None,
    encoder: str | None = None,
    quality: int | None = None,
    preset: str | None = None,
    audio: str | None = None,
    progress: Callable[[float, int, int], None] | None = None,
    quiet: bool = False,
    debug: bool = False,
) -> dict[str, Any]:
    """Incruste l'overlay dans la vidéo.

    L'overlay est rendu image par image par Pillow puis envoyé brut (RGBA) dans
    le pipe FFmpeg. FFmpeg décode/encode en parallèle et applique le filtre
    ``overlay`` : aucune séquence PNG intermédiaire sur disque.
    """
    require_ffmpeg()
    config = timeline.config
    video_info = timeline.video_info
    out_w, out_h = width or 0, height or 0
    if not out_w or not out_h:
        default_w, default_h = resolve_output_size(video_info, config)
        out_w = out_w or default_w
        out_h = out_h or default_h
    out_fps = float(fps or resolve_fps(video_info, config))

    source_duration = float(video_info.get("duration") or 0.0)
    start = max(0.0, float(start))
    if source_duration > 0:
        start = min(start, max(0.0, source_duration - 0.05))
        if duration is None:
            duration = source_duration - start
        else:
            duration = min(float(duration), source_duration - start)
    duration = float(duration if duration is not None else max(0.1, timeline.duration - start))
    if duration <= 0:
        raise ValueError("Durée de rendu nulle.")

    total_frames = max(1, int(math.ceil(duration * out_fps - 1e-6)))
    encoder = choose_encoder(encoder or (config.get("video") or {}).get("encoder", "auto"))
    quality = int(quality if quality is not None else (config.get("video") or {}).get("quality", 20))
    preset = preset or (config.get("video") or {}).get("preset", "medium")
    audio = audio or (config.get("video") or {}).get("audio", "aac")

    os.makedirs(os.path.dirname(os.path.abspath(out_path)) or ".", exist_ok=True)

    filter_graph = (
        f"[0:v]scale={out_w}:{out_h}:flags=lanczos,setsar=1,"
        f"fps={_fmt_rate(out_fps)},setpts=PTS-STARTPTS[base];"
        f"[base][1:v]overlay=0:0:format=auto:shortest=0[out]"
    )

    cmd = [ffmpeg_bin(), "-hide_banner", "-loglevel", "error", "-y"]
    cmd += ["-ss", f"{start:.6f}", "-i", video_path]
    cmd += [
        "-f",
        "rawvideo",
        "-pix_fmt",
        "rgba",
        "-s",
        f"{out_w}x{out_h}",
        "-r",
        _fmt_rate(out_fps),
        "-i",
        "-",
        "-filter_complex",
        filter_graph,
        "-map",
        "[out]",
    ]
    if audio != "none" and video_info.get("has_audio"):
        cmd += ["-map", "0:a?"]
    cmd += encoder_args(encoder, quality, preset)
    if audio == "copy":
        cmd += ["-c:a", "copy"]
    elif audio != "none":
        cmd += ["-c:a", "aac", "-b:a", "192k"]
    cmd += [
        "-t",
        f"{duration:.6f}",
        "-movflags",
        "+faststart",
        "-max_muxing_queue_size",
        "2048",
        out_path,
    ]

    renderer.set_debug(bool(debug))

    proc = subprocess.Popen(
        cmd,
        stdin=subprocess.PIPE,
        stdout=subprocess.DEVNULL,
        stderr=subprocess.PIPE,
        bufsize=1024 * 1024,
    )
    stderr_lines: list[str] = []

    def drain() -> None:
        assert proc.stderr is not None
        for raw in proc.stderr:
            line = raw.decode("utf-8", errors="replace").rstrip()
            if line:
                stderr_lines.append(line)
                if len(stderr_lines) > 80:
                    del stderr_lines[:40]

    thread = threading.Thread(target=drain, daemon=True)
    thread.start()

    assert proc.stdin is not None
    try:
        for index in range(total_frames):
            video_t = start + index / out_fps
            frame = timeline.frame(video_t)
            image, _boxes = renderer.render(frame, out_w, out_h)
            try:
                proc.stdin.write(image.tobytes())
            except BrokenPipeError:
                break
            if progress:
                progress((index + 1) / total_frames, index + 1, total_frames)
        try:
            proc.stdin.close()
        except (BrokenPipeError, OSError):
            pass
        code = proc.wait()
    except KeyboardInterrupt:
        proc.kill()
        raise
    finally:
        thread.join(timeout=2)

    if code != 0:
        tail = "\n".join(stderr_lines[-20:])
        raise FFmpegError(f"FFmpeg a échoué (code {code}) :\n{tail}")

    return {
        "path": os.path.abspath(out_path),
        "width": out_w,
        "height": out_h,
        "fps": out_fps,
        "frames": total_frames,
        "duration": duration,
        "start": start,
        "encoder": encoder,
    }


def _fmt_rate(fps: float) -> str:
    # 30000/1001 pour le NTSC, sinon décimal court.
    nearest = Fraction(fps).limit_denominator(1001)
    if abs(float(nearest) - fps) < 0.0005:
        return f"{nearest.numerator}/{nearest.denominator}"
    return f"{fps:.6f}".rstrip("0").rstrip(".")


def extract_frame(video_path: str, t: float, out_path: str) -> str:
    require_ffmpeg()
    os.makedirs(os.path.dirname(os.path.abspath(out_path)) or ".", exist_ok=True)
    cmd = [
        ffmpeg_bin(),
        "-hide_banner",
        "-loglevel",
        "error",
        "-y",
        "-ss",
        f"{max(0.0, t):.6f}",
        "-i",
        video_path,
        "-frames:v",
        "1",
        "-q:v",
        "2",
        out_path,
    ]
    proc = subprocess.run(cmd, capture_output=True, text=True, encoding="utf-8", errors="replace")
    if proc.returncode != 0:
        raise FFmpegError(f"Extraction d'image impossible : {proc.stderr.strip()}")
    return os.path.abspath(out_path)
