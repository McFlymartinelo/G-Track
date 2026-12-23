"""Interface locale (HTTP + canvas vidéo) pour régler la synchro et l'overlay.

Le navigateur affiche la vidéo source (avec Range requests) et reçoit l'overlay
en PNG transparent, rendu par le **même** moteur Pillow que l'export final :
ce que l'on voit est exactement ce qui sera encodé.
"""

from __future__ import annotations

import copy
import io
import json
import math
import mimetypes
import os
import re
import threading
import time
import webbrowser
from collections import OrderedDict
from http import HTTPStatus
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from typing import Any
from urllib.parse import parse_qs, urlparse

from .config import deep_merge, default_config, merge_header_thresholds, save_config
from .ffmpeg import probe_video, render_video, resolve_fps, resolve_output_size
from .render import Renderer
from .telemetry import TelemetrySession
from .timeline import Timeline

_ASSETS = Path(__file__).resolve().parent / "ui_assets"


class ExportJob:
    def __init__(self) -> None:
        self.lock = threading.Lock()
        self.thread: threading.Thread | None = None
        self.status: dict[str, Any] = {
            "state": "idle",
            "progress": 0.0,
            "frames": 0,
            "total": 0,
            "output": None,
            "error": None,
            "started_at": None,
            "elapsed": 0.0,
        }

    @property
    def running(self) -> bool:
        with self.lock:
            return self.status.get("state") == "running"

    def snapshot(self) -> dict[str, Any]:
        with self.lock:
            data = dict(self.status)
        if data.get("started_at") and data.get("state") == "running":
            data["elapsed"] = round(time.time() - data["started_at"], 1)
        return data

    def start(
        self,
        *,
        state: "AppState",
        start: float,
        duration: float | None,
        scale: float,
        encoder: str,
        quality: int,
    ) -> None:
        with self.lock:
            if self.status.get("state") == "running":
                raise RuntimeError("Un export est déjà en cours.")
            self.status = {
                "state": "running",
                "progress": 0.0,
                "frames": 0,
                "total": 0,
                "output": None,
                "error": None,
                "started_at": time.time(),
                "elapsed": 0.0,
            }

        thread = threading.Thread(
            target=self._run,
            args=(state, start, duration, scale, encoder, quality),
            daemon=True,
        )
        self.thread = thread
        thread.start()

    def _run(
        self,
        state: "AppState",
        start: float,
        duration: float | None,
        scale: float,
        encoder: str,
        quality: int,
    ) -> None:
        try:
            info = state.video_info
            # Instantané : un changement de preset pendant l'export ne doit pas
            # modifier la scène en cours, ni partager le Renderer de l'UI.
            config = copy.deepcopy(state.config)
            timeline = Timeline(state.session, config, info, state.circuits_path)
            renderer = Renderer(config)

            src_w, src_h = resolve_output_size(info, config)
            width = max(2, int(round(src_w * scale / 2) * 2))
            height = max(2, int(round(src_h * scale / 2) * 2))
            fps = resolve_fps(info, config)
            stem = os.path.splitext(os.path.basename(state.video_path))[0]
            output = os.path.join(
                os.path.dirname(os.path.abspath(state.video_path)),
                f"{stem}_overlay.mp4",
            )

            def progress(fraction: float, index: int, total: int) -> None:
                with self.lock:
                    self.status.update(
                        {
                            "progress": round(fraction * 100, 1),
                            "frames": index,
                            "total": total,
                        }
                    )

            result = render_video(
                state.video_path,
                output,
                timeline,
                renderer,
                start=start,
                duration=duration,
                width=width,
                height=height,
                fps=fps,
                encoder=encoder,
                quality=quality,
                progress=progress,
                quiet=True,
            )
            with self.lock:
                self.status.update(
                    {
                        "state": "done",
                        "progress": 100.0,
                        "output": result["path"],
                        "frames": result["frames"],
                        "total": result["frames"],
                        "elapsed": round(time.time() - self.status["started_at"], 1),
                    }
                )
        except Exception as exc:  # noqa: BLE001 - remonté à l'UI
            with self.lock:
                self.status.update(
                    {
                        "state": "error",
                        "error": str(exc),
                        "elapsed": round(time.time() - (self.status.get("started_at") or time.time()), 1),
                    }
                )


class AppState:
    def __init__(
        self,
        session: TelemetrySession,
        config: dict[str, Any],
        config_path: str | None,
        video_path: str,
        circuits_path: str | None,
    ) -> None:
        self.session = session
        self.config = merge_header_thresholds(config, session.meta)
        self.config_path = config_path
        self.video_path = os.path.abspath(video_path)
        self.circuits_path = circuits_path
        self.video_info = probe_video(video_path)
        self.lock = threading.RLock()
        self.version = 1
        self.cache: OrderedDict[tuple[Any, ...], tuple[bytes, list[dict[str, Any]], int, int]] = OrderedDict()
        self.export = ExportJob()
        self.summary = session.summary()
        self._rebuild()

    def _rebuild(self) -> None:
        self.timeline = Timeline(
            self.session, self.config, self.video_info, self.circuits_path
        )
        self.renderer = Renderer(self.config)
        self.version += 1
        self.cache.clear()

    def set_config(self, config: dict[str, Any], *, save: bool = False) -> None:
        with self.lock:
            if not isinstance(config.get("widgets"), list):
                raise ValueError("'widgets' doit être une liste.")
            self.config = merge_header_thresholds(deep_merge(default_config(), config), self.session.meta)
            self._rebuild()
            if save:
                self.save()

    def update_sync(self, payload: dict[str, Any]) -> None:
        with self.lock:
            sync = self.config.setdefault("sync", {})
            for key in ("mode", "marker_label", "video_marker_time", "offset_s", "anchors"):
                if key in payload:
                    sync[key] = payload[key]
            self._rebuild()

    def save(self) -> str:
        path = self.config_path or os.path.join(os.getcwd(), "preset.gtrack.json")
        save_config(self.config, path)
        self.config_path = path
        return os.path.abspath(path)

    def render_at(self, t: float, width: int) -> tuple[bytes, list[dict[str, Any]], int, int]:
        info = self.video_info
        src_w = int(info["display_width"])
        src_h = int(info["display_height"])
        if not math.isfinite(float(width)):
            width = 1280
        width = max(160, min(int(width), 1920))
        height = max(2, int(round(width * src_h / src_w / 2) * 2))
        if not math.isfinite(float(t)):
            t = 0.0
        t = max(0.0, min(float(t), max(0.0, float(info.get("duration") or 0.0) - 0.001)))
        key = (round(t, 3), width, self.version)
        with self.lock:
            cached = self.cache.get(key)
            if cached is not None:
                self.cache.move_to_end(key)
                return cached
            image, boxes = self.renderer.render(self.timeline.frame(t), width, height)
            buf = io.BytesIO()
            image.save(buf, format="PNG", compress_level=1)
            data = (buf.getvalue(), boxes, width, height)
            self.cache[key] = data
            while len(self.cache) > 48:
                self.cache.popitem(last=False)
            return data

    @staticmethod
    def _frame_values(frame: Any) -> dict[str, Any]:
        return {
            "speed_kmh": frame.value("speed_kmh"),
            "rpm": frame.value("rpm"),
            "gear": frame.value("gear"),
            "throttle_pct": frame.value("throttle_pct"),
            "brake_bar": frame.value("brake_bar"),
            "oil_temp_c": frame.value("oil_temp_c"),
            "water_temp_c": frame.value("water_temp_c"),
            "lap_number": frame.lap.number,
            "lap_total": frame.lap.total,
            "lap_time": frame.lap.current_s,
            "best_lap": frame.lap.best_s,
            "last_lap": frame.lap.last_s,
            "delta": frame.lap.delta_s,
            "sectors": frame.lap.sectors,
            "best_sectors": frame.lap.best_sectors,
        }

    def values_payload(self, t: float) -> dict[str, Any]:
        if not math.isfinite(float(t)):
            t = 0.0
        frame = self.timeline.frame(t)
        return {
            "time": {"video": float(t), "telemetry": frame.telemetry_t},
            "values": self._frame_values(frame),
        }

    def state_payload(self, t: float, width: int) -> dict[str, Any]:
        if not math.isfinite(float(t)):
            t = 0.0
        _png, boxes, rw, rh = self.render_at(t, width)
        frame = self.timeline.frame(t)
        values = self._frame_values(frame)
        tm = self.timeline.time_map
        return {
            "video": {
                "path": self.video_path,
                "duration": self.video_info.get("duration"),
                "width": self.video_info.get("display_width"),
                "height": self.video_info.get("display_height"),
                "fps": self.video_info.get("fps"),
                "has_audio": self.video_info.get("has_audio"),
            },
            "session": self.summary,
            "markers": [
                {"label": m.label, "t": m.t} for m in self.session.markers
            ],
            "sync": {
                "mode": tm.mode,
                "note": tm.note,
                "anchors": [list(a) for a in tm.anchors],
                "warnings": tm.warnings,
                "config": self.config.get("sync"),
            },
            "time": {"video": float(t), "telemetry": frame.telemetry_t},
            "values": values,
            "boxes": boxes,
            "render": {"width": rw, "height": rh},
            "version": self.version,
            "export": self.export.snapshot(),
        }


class Handler(BaseHTTPRequestHandler):
    server_version = "GTrackOverlay/0.1"

    @property
    def state(self) -> AppState:
        return self.server.state  # type: ignore[attr-defined]

    def log_message(self, fmt: str, *args: Any) -> None:
        return

    # ------------------------------------------------------------------ #
    # GET
    # ------------------------------------------------------------------ #

    def do_GET(self) -> None:  # noqa: N802
        parsed = urlparse(self.path)
        path = parsed.path
        query = parse_qs(parsed.query)
        try:
            if path in ("/", "/index.html"):
                self._send_asset("index.html", "text/html; charset=utf-8")
            elif path == "/style.css":
                self._send_asset("style.css", "text/css; charset=utf-8")
            elif path == "/app.js":
                self._send_asset("app.js", "application/javascript; charset=utf-8")
            elif path == "/video":
                self._serve_video()
            elif path == "/overlay":
                self._serve_overlay(query)
            elif path == "/api/state":
                t = _float(query.get("t", ["0"])[0])
                width = int(_float(query.get("w", ["1280"])[0]))
                self._json(self.state.state_payload(t, width))
            elif path == "/api/values":
                t = _float(query.get("t", ["0"])[0])
                self._json(self.state.values_payload(t))
            elif path == "/api/config":
                self._json({"config": self.state.config, "path": self.state.config_path})
            elif path == "/api/export/status":
                self._json(self.state.export.snapshot())
            elif path == "/export/file":
                self._serve_export(query)
            else:
                self._error(HTTPStatus.NOT_FOUND, "route inconnue")
        except (BrokenPipeError, ConnectionResetError, ConnectionAbortedError):
            # Le navigateur annule souvent une requête vidéo lors d'un seek.
            pass
        except Exception as exc:  # noqa: BLE001
            try:
                self._error(HTTPStatus.INTERNAL_SERVER_ERROR, str(exc))
            except (BrokenPipeError, ConnectionResetError, ConnectionAbortedError):
                pass

    # ------------------------------------------------------------------ #
    # POST
    # ------------------------------------------------------------------ #

    def do_POST(self) -> None:  # noqa: N802
        parsed = urlparse(self.path)
        try:
            body = self._read_json()
            if parsed.path == "/api/sync":
                self.state.update_sync(body)
                t = float(body.get("t", 0.0))
                width = int(float(body.get("w", 1280)))
                self._json(self.state.state_payload(t, width))
            elif parsed.path == "/api/config":
                config = body.get("config", body)
                self.state.set_config(config)
                self._json({"ok": True, "config": self.state.config})
            elif parsed.path == "/api/save":
                path = self.state.save()
                self._json({"ok": True, "path": path})
            elif parsed.path == "/api/export":
                if self.state.export.running:
                    self._json({"ok": False, "error": "Export déjà en cours."}, HTTPStatus.CONFLICT)
                    return
                self.state.export.start(
                    state=self.state,
                    start=float(body.get("start", 0.0) or 0.0),
                    duration=float(body["duration"]) if body.get("duration") else None,
                    scale=max(0.1, min(2.0, float(body.get("scale", 1.0) or 1.0))),
                    encoder=str(body.get("encoder") or "auto"),
                    quality=int(body.get("quality", 20) or 20),
                )
                self._json({"ok": True, "status": self.state.export.snapshot()})
            elif parsed.path == "/api/beep":
                # Petit repère sonore optionnel pour caler un clap.
                self._json({"ok": True})
            else:
                self._error(HTTPStatus.NOT_FOUND, "route inconnue")
        except Exception as exc:  # noqa: BLE001
            self._error(HTTPStatus.BAD_REQUEST, str(exc))

    def do_HEAD(self) -> None:  # noqa: N802
        if urlparse(self.path).path == "/video":
            self._serve_video(head_only=True)
        else:
            self._error(HTTPStatus.NOT_FOUND, "route inconnue")

    # ------------------------------------------------------------------ #
    # Helpers
    # ------------------------------------------------------------------ #

    def _send_asset(self, name: str, content_type: str) -> None:
        path = _ASSETS / name
        if not path.exists():
            self._error(HTTPStatus.NOT_FOUND, f"asset manquant : {name}")
            return
        data = path.read_bytes()
        self.send_response(HTTPStatus.OK)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(data)))
        self.send_header("Cache-Control", "no-cache")
        self.end_headers()
        self.wfile.write(data)

    def _json(self, payload: Any, status: HTTPStatus = HTTPStatus.OK) -> None:
        data = json.dumps(payload, ensure_ascii=False, allow_nan=False).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(data)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(data)

    def _error(self, status: HTTPStatus, message: str) -> None:
        data = json.dumps({"error": message}, ensure_ascii=False).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def _read_json(self) -> dict[str, Any]:
        length = int(self.headers.get("Content-Length") or 0)
        if length <= 0:
            return {}
        raw = self.rfile.read(length)
        try:
            data = json.loads(raw.decode("utf-8"))
        except json.JSONDecodeError as exc:
            raise ValueError(f"JSON invalide : {exc}") from exc
        if not isinstance(data, dict):
            raise ValueError("corps JSON attendu (objet)")
        return data

    def _serve_overlay(self, query: dict[str, list[str]]) -> None:
        t = _float(query.get("t", ["0"])[0])
        width = int(_float(query.get("w", ["1280"])[0]))
        data, _boxes, _w, _h = self.state.render_at(t, width)
        self.send_response(HTTPStatus.OK)
        self.send_header("Content-Type", "image/png")
        self.send_header("Content-Length", str(len(data)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(data)

    def _serve_video(self, head_only: bool = False) -> None:
        path = self.state.video_path
        size = os.path.getsize(path)
        ctype = mimetypes.guess_type(path)[0] or "video/mp4"
        range_header = self.headers.get("Range")
        start, end = 0, size - 1
        status = HTTPStatus.OK
        if range_header:
            match = re.match(r"bytes=(\d*)-(\d*)", range_header)
            if match:
                if match.group(1):
                    start = int(match.group(1))
                    if match.group(2):
                        end = int(match.group(2))
                elif match.group(2):
                    # Requête suffixe : bytes=-N → les N derniers octets.
                    start = max(0, size - int(match.group(2)))
                    end = size - 1
                end = min(end, size - 1)
                if start >= size or start > end:
                    self.send_response(HTTPStatus.REQUESTED_RANGE_NOT_SATISFIABLE)
                    self.send_header("Content-Range", f"bytes */{size}")
                    self.end_headers()
                    return
                status = HTTPStatus.PARTIAL_CONTENT

        length = end - start + 1
        self.send_response(status)
        self.send_header("Content-Type", ctype)
        self.send_header("Accept-Ranges", "bytes")
        self.send_header("Content-Length", str(length))
        if status == HTTPStatus.PARTIAL_CONTENT:
            self.send_header("Content-Range", f"bytes {start}-{end}/{size}")
        self.end_headers()
        if head_only:
            return
        try:
            with open(path, "rb") as fh:
                fh.seek(start)
                remaining = length
                while remaining > 0:
                    chunk = fh.read(min(256 * 1024, remaining))
                    if not chunk:
                        break
                    self.wfile.write(chunk)
                    remaining -= len(chunk)
        except (BrokenPipeError, ConnectionResetError, ConnectionAbortedError):
            return

    def _serve_export(self, query: dict[str, list[str]]) -> None:
        status = self.state.export.snapshot()
        path = status.get("output")
        if not path or not os.path.exists(path):
            self._error(HTTPStatus.NOT_FOUND, "aucun export disponible")
            return
        size = os.path.getsize(path)
        download = query.get("download", ["0"])[0] in ("1", "true")
        self.send_response(HTTPStatus.OK)
        self.send_header("Content-Type", "video/mp4")
        self.send_header("Content-Length", str(size))
        self.send_header(
            "Content-Disposition",
            f'{"attachment" if download else "inline"}; filename="{os.path.basename(path)}"',
        )
        self.end_headers()
        try:
            with open(path, "rb") as fh:
                while True:
                    chunk = fh.read(256 * 1024)
                    if not chunk:
                        break
                    self.wfile.write(chunk)
        except (BrokenPipeError, ConnectionResetError, ConnectionAbortedError):
            return


def _float(value: Any, default: float = 0.0) -> float:
    try:
        parsed = float(value)
    except (TypeError, ValueError):
        return default
    return parsed if math.isfinite(parsed) else default


def run_server(
    *,
    session: TelemetrySession,
    config: dict[str, Any],
    config_path: str | None,
    video_path: str,
    circuits_path: str | None,
    host: str = "127.0.0.1",
    port: int = 8765,
    open_browser: bool = True,
) -> int:
    state = AppState(session, config, config_path, video_path, circuits_path)
    server = ThreadingHTTPServer((host, port), Handler)
    server.state = state  # type: ignore[attr-defined]
    server.daemon_threads = True  # type: ignore[attr-defined]

    url = f"http://{host}:{port}/"
    print(f"G-Track overlay UI : {url}")
    print(f"Vidéo   : {state.video_path}")
    print(f"Config  : {state.config_path or '(non enregistrée)'}")
    print("Ctrl+C pour arrêter.")
    if open_browser:
        threading.Timer(0.7, lambda: _open(url)).start()
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        print("\nArrêt.")
    finally:
        server.server_close()
    return 0


def _open(url: str) -> None:
    try:
        webbrowser.open(url)
    except Exception:
        pass
