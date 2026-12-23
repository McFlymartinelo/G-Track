"""Rendu Pillow des overlays (résolution indépendante, transparent RGBA).

Chaque widget est dessiné dans une petite image locale puis composé sur
l'image finale. Le renderer renvoie aussi les boîtes englobantes, utilisées par
l'interface web pour déplacer les widgets à la souris.
"""

from __future__ import annotations

import math
import os
from dataclasses import dataclass
from functools import lru_cache
from typing import Any

import numpy as np
from PIL import Image, ImageColor, ImageDraw, ImageFont

from .config import threshold_for
from .timeline import FrameData, fmt_delta, fmt_lap

Color = tuple[int, int, int, int]

_FONT_CANDIDATES: dict[str, dict[str, list[str]]] = {
    "bahnschrift": {
        "regular": [
            r"C:\Windows\Fonts\bahnschrift.ttf",
            "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf",
            "/System/Library/Fonts/Supplemental/Arial.ttf",
        ],
        "semibold": [
            r"C:\Windows\Fonts\bahnschrift.ttf",
            r"C:\Windows\Fonts\seguisb.ttf",
            "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf",
            "/System/Library/Fonts/Supplemental/Arial Bold.ttf",
        ],
        "bold": [
            r"C:\Windows\Fonts\bahnschrift.ttf",
            r"C:\Windows\Fonts\arialbd.ttf",
            "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf",
            "/System/Library/Fonts/Supplemental/Arial Bold.ttf",
        ],
    },
    "segoe": {
        "regular": [
            r"C:\Windows\Fonts\segoeui.ttf",
            "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf",
            "/System/Library/Fonts/Supplemental/Arial.ttf",
        ],
        "semibold": [
            r"C:\Windows\Fonts\seguisb.ttf",
            "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf",
            "/System/Library/Fonts/Supplemental/Arial Bold.ttf",
        ],
        "bold": [
            r"C:\Windows\Fonts\segoeuib.ttf",
            "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf",
            "/System/Library/Fonts/Supplemental/Arial Bold.ttf",
        ],
    },
    "consolas": {
        "regular": [
            r"C:\Windows\Fonts\consola.ttf",
            "/usr/share/fonts/truetype/dejavu/DejaVuSansMono.ttf",
            "/System/Library/Fonts/Menlo.ttc",
        ],
        "semibold": [
            r"C:\Windows\Fonts\consolab.ttf",
            "/usr/share/fonts/truetype/dejavu/DejaVuSansMono-Bold.ttf",
            "/System/Library/Fonts/Menlo.ttc",
        ],
        "bold": [
            r"C:\Windows\Fonts\consolab.ttf",
            "/usr/share/fonts/truetype/dejavu/DejaVuSansMono-Bold.ttf",
            "/System/Library/Fonts/Menlo.ttc",
        ],
    },
}
_FONT_CACHE: dict[tuple[str, int, str], ImageFont.FreeTypeFont] = {}

_ANCHORS = {
    "top-left": (0.0, 0.0),
    "top": (0.5, 0.0),
    "top-center": (0.5, 0.0),
    "top-right": (1.0, 0.0),
    "left": (0.0, 0.5),
    "center": (0.5, 0.5),
    "right": (1.0, 0.5),
    "bottom-left": (0.0, 1.0),
    "bottom": (0.5, 1.0),
    "bottom-center": (0.5, 1.0),
    "bottom-right": (1.0, 1.0),
}


def parse_color(value: Any, alpha: float = 1.0) -> Color:
    if isinstance(value, (tuple, list)):
        if len(value) == 3:
            return (int(value[0]), int(value[1]), int(value[2]), int(255 * alpha))
        if len(value) >= 4:
            return (
                int(value[0]),
                int(value[1]),
                int(value[2]),
                int(float(value[3]) * alpha),
            )
    if not value:
        value = "#FFFFFFFF"
    text = str(value).strip()
    try:
        if text.startswith("#") and len(text) == 9:
            r = int(text[1:3], 16)
            g = int(text[3:5], 16)
            b = int(text[5:7], 16)
            a = int(text[7:9], 16)
            return (r, g, b, int(a * alpha))
        rgb = ImageColor.getrgb(text)
        return (rgb[0], rgb[1], rgb[2], int(255 * alpha))
    except ValueError:
        return (255, 255, 255, int(255 * alpha))


def _with_alpha(color: Color, alpha: float) -> Color:
    return (color[0], color[1], color[2], int(color[3] * max(0.0, min(1.0, alpha))))


@lru_cache(maxsize=1024)
def _font_file(family: str, weight: str) -> tuple[str, str | None]:
    candidates = _FONT_CANDIDATES.get(family.lower())
    if candidates is None:
        if os.path.exists(family):
            return family, None
        candidates = _FONT_CANDIDATES["bahnschrift"]
    for path in candidates.get(weight, candidates["regular"]):
        if os.path.exists(path):
            variation = None
            if os.path.basename(path).lower() == "bahnschrift.ttf":
                variation = {"semibold": "SemiBold", "bold": "Bold"}.get(weight)
            return path, variation
    # Dernier recours : police livrée avec Pillow.
    return "", None


def get_font(family: str, size: float, weight: str = "regular") -> ImageFont.FreeTypeFont:
    size_i = max(7, int(round(size)))
    key = (family, size_i, weight)
    cached = _FONT_CACHE.get(key)
    if cached is not None:
        return cached
    path, variation = _font_file(family, weight)
    try:
        font = ImageFont.truetype(path, size_i) if path else ImageFont.load_default(size_i)
        if variation:
            try:
                font.set_variation_by_name(variation)
            except Exception:
                pass
    except Exception:
        font = ImageFont.load_default(size_i)
    _FONT_CACHE[key] = font
    return font


@dataclass
class RenderTheme:
    text: Color
    muted: Color
    accent: Color
    green: Color
    amber: Color
    red: Color
    violet: Color
    panel: Color
    panel_alt: Color
    line: Color
    radius: float
    shadow: bool
    font: str
    mono: str


class Renderer:
    def __init__(self, config: dict[str, Any]) -> None:
        self.config = config
        self.theme = self._make_theme(config.get("theme") or {})
        self.debug = False
        self._map_cache: dict[Any, Any] = {}
        self._last_size: tuple[int, int] = (0, 0)

    # ------------------------------------------------------------------ #
    # API
    # ------------------------------------------------------------------ #

    def set_debug(self, enabled: bool) -> None:
        self.debug = enabled

    def render(
        self, frame: FrameData, width: int, height: int
    ) -> tuple[Image.Image, list[dict[str, Any]]]:
        width = max(2, int(width))
        height = max(2, int(height))
        self._last_size = (width, height)
        image = Image.new("RGBA", (width, height), (0, 0, 0, 0))
        boxes: list[dict[str, Any]] = []
        u = height / 1080.0

        for widget in self.config.get("widgets") or []:
            if widget.get("enabled", True) is False:
                continue
            try:
                local, box = self._draw_widget(widget, frame, width, height, u)
            except Exception as exc:  # un widget cassé ne doit pas stopper l'export
                self._draw_error(image, widget, exc, u)
                continue
            if local is None:
                continue
            x, y = self._place(box["w"], box["h"], widget, width, height)
            image.alpha_composite(local, (int(round(x)), int(round(y))))
            boxes.append(
                {
                    "id": widget.get("id") or widget.get("type"),
                    "type": widget.get("type"),
                    "x": int(round(x)),
                    "y": int(round(y)),
                    "w": int(box["w"]),
                    "h": int(box["h"]),
                    "pos": list(widget.get("pos") or [0.5, 0.5]),
                    "anchor": widget.get("anchor", "center"),
                }
            )

        if self.debug:
            self._draw_debug(image, frame, width, height, u)

        return image, boxes

    # ------------------------------------------------------------------ #
    # Placement
    # ------------------------------------------------------------------ #

    def _place(self, w: float, h: float, widget: dict[str, Any], W: int, H: int) -> tuple[float, float]:
        pos = widget.get("pos") or [0.5, 0.5]
        try:
            px, py = float(pos[0]), float(pos[1])
        except (TypeError, ValueError, IndexError):
            px, py = 0.5, 0.5
        anchor = str(widget.get("anchor") or "center").lower().replace("_", "-")
        ax, ay = _ANCHORS.get(anchor, (0.5, 0.5))
        x = px * W - ax * w
        y = py * H - ay * h
        # Garde le widget dans l'image (sauf volonté explicite de déborder).
        if widget.get("clamp", True):
            x = min(max(x, 0.0), max(0.0, W - w))
            y = min(max(y, 0.0), max(0.0, H - h))
        return x, y

    # ------------------------------------------------------------------ #
    # Thème / helpers
    # ------------------------------------------------------------------ #

    def _make_theme(self, raw: dict[str, Any]) -> RenderTheme:
        return RenderTheme(
            text=parse_color(raw.get("text", "#E8EEF5")),
            muted=parse_color(raw.get("muted", "#7D8DA0")),
            accent=parse_color(raw.get("accent", "#3DD6F5")),
            green=parse_color(raw.get("green", "#31D0AA")),
            amber=parse_color(raw.get("amber", "#FFB020")),
            red=parse_color(raw.get("red", "#FF4136")),
            violet=parse_color(raw.get("violet", "#A98BFF")),
            panel=parse_color(raw.get("panel", "#070A0ED9")),
            panel_alt=parse_color(raw.get("panel_alt", "#0E1319E6")),
            line=parse_color(raw.get("line", "#26313D")),
            radius=float(raw.get("radius", 14)),
            shadow=bool(raw.get("shadow", True)),
            font=str(raw.get("font", "bahnschrift")),
            mono=str(raw.get("mono", "consolas")),
        )

    def _panel(
        self,
        draw: ImageDraw.ImageDraw,
        box: tuple[float, float, float, float],
        u: float,
        *,
        fill: Color | None = None,
        radius: float | None = None,
        outline: Color | None = None,
    ) -> None:
        r = (self.theme.radius if radius is None else radius) * u
        fill = fill or self.theme.panel
        outline = outline or _with_alpha(self.theme.line, 0.95)
        draw.rounded_rectangle(
            box,
            radius=max(2, r),
            fill=fill,
            outline=outline,
            width=max(1, int(round(1.2 * u))),
        )

    def _text(
        self,
        draw: ImageDraw.ImageDraw,
        xy: tuple[float, float],
        text: str,
        font: ImageFont.FreeTypeFont,
        fill: Color,
        *,
        anchor: str = "la",
        u: float = 1.0,
        shadow: bool | None = None,
    ) -> None:
        if shadow is None:
            shadow = self.theme.shadow
        if shadow and fill[3] > 20:
            draw.text(
                (xy[0], xy[1] + max(1.0, 1.6 * u)),
                text,
                font=font,
                fill=(0, 0, 0, 150),
                anchor=anchor,
            )
        draw.text(xy, text, font=font, fill=fill, anchor=anchor)

    @staticmethod
    def _text_width(font: ImageFont.FreeTypeFont, text: str) -> float:
        return float(font.getlength(text))

    def _label(
        self,
        draw: ImageDraw.ImageDraw,
        xy: tuple[float, float],
        text: str,
        size: float,
        fill: Color,
        *,
        u: float,
        tracking: float = 1.2,
        anchor: str = "la",
    ) -> float:
        font = get_font(self.theme.font, size, "semibold")
        text = text.upper()
        # Espacement des lettres : dessin caractère par caractère.
        widths = [self._text_width(font, ch) for ch in text]
        total = sum(widths) + tracking * u * max(0, len(text) - 1)
        x, y = xy
        if anchor[0] == "r":
            x -= total
        elif anchor[0] == "m":
            x -= total / 2
        for ch, w in zip(text, widths):
            draw.text((x, y), ch, font=font, fill=fill)
            x += w + tracking * u
        return total

    def _fmt_value(
        self, value: float | int | None, decimals: int = 0, *, signed: bool = False
    ) -> str:
        if value is None:
            return "—"
        try:
            number = float(value)
        except (TypeError, ValueError):
            return str(value)
        if decimals <= 0:
            text = f"{int(round(number)):,}".replace(",", " ")
        else:
            text = f"{number:,.{decimals}f}".replace(",", " ")
        if signed and number > 0:
            text = "+" + text
        return text

    def _threshold_color(self, key: str, value: float | int | None, widget: dict[str, Any] | None = None) -> Color:
        if value is None:
            return self.theme.muted
        th = threshold_for(self.config, key, widget)
        warn = th.get("warn")
        alert = th.get("alert")
        direction = str(th.get("direction") or "high").lower()
        val = float(value)
        if alert is not None:
            try:
                alert_f = float(alert)
                if (direction == "low" and val <= alert_f) or (direction != "low" and val >= alert_f):
                    return self.theme.red
            except (TypeError, ValueError):
                pass
        if warn is not None:
            try:
                warn_f = float(warn)
                if (direction == "low" and val <= warn_f) or (direction != "low" and val >= warn_f):
                    return self.theme.amber
            except (TypeError, ValueError):
                pass
        return self.theme.text

    # ------------------------------------------------------------------ #
    # Dispatch widget
    # ------------------------------------------------------------------ #

    def _draw_widget(
        self, widget: dict[str, Any], frame: FrameData, W: int, H: int, u: float
    ) -> tuple[Image.Image | None, dict[str, float]]:
        scale = float(widget.get("scale", 1.0) or 1.0) * u
        wtype = str(widget.get("type") or "text").lower()
        fn = {
            "speed": self._w_speed,
            "rpm": self._w_rpm,
            "gear": self._w_gear,
            "lap": self._w_lap,
            "sectors": self._w_sectors,
            "values": self._w_values,
            "map": self._w_map,
            "bars": self._w_bars,
            "text": self._w_text,
            "timecode": self._w_timecode,
        }.get(wtype)
        if fn is None:
            raise ValueError(f"type de widget inconnu : {wtype}")
        return fn(widget, frame, W, H, scale, u)

    # ------------------------------------------------------------------ #
    # Widget : vitesse (jauge circulaire)
    # ------------------------------------------------------------------ #

    def _speed_display(self, frame: FrameData, widget: dict[str, Any]) -> tuple[float | None, str, float]:
        raw = frame.value("speed_kmh")
        units = (self.config.get("units") or {}).get("speed", "kmh")
        max_raw = float(widget.get("max", 300) or 300)
        if units == "mph":
            value = float(raw) * 0.621371 if raw is not None else None
            return value, "mph", max_raw * 0.621371
        return (float(raw) if raw is not None else None), "km/h", max_raw

    def _w_speed(
        self, widget: dict[str, Any], frame: FrameData, W: int, H: int, s: float, u: float
    ) -> tuple[Image.Image, dict[str, float]]:
        value, unit, vmax = self._speed_display(frame, widget)
        gauge = bool(widget.get("gauge", True))
        if gauge:
            d = 262.0 * s
            pad = 8.0 * s
            image = Image.new("RGBA", (int(math.ceil(d)), int(math.ceil(d))), (0, 0, 0, 0))
            draw = ImageDraw.Draw(image)
            # Disque de fond pour la lisibilité sur toutes les images.
            draw.ellipse(
                (pad, pad, d - pad, d - pad),
                fill=(7, 10, 14, 178),
                outline=_with_alpha(self.theme.line, 0.9),
                width=max(1, int(1.2 * s)),
            )
            ring_pad = 19.0 * s
            ring_box = (ring_pad, ring_pad, d - ring_pad, d - ring_pad)
            ring_w = max(3, int(8.0 * s))
            draw.arc(ring_box, 135, 405, fill=_with_alpha(self.theme.line, 0.9), width=ring_w)

            frac = 0.0 if value is None else max(0.0, min(1.0, value / vmax if vmax else 0.0))
            if value is not None:
                color = (
                    self.theme.red
                    if frac >= 0.87
                    else self.theme.amber
                    if frac >= 0.72
                    else self.theme.accent
                )
                end = 135 + 270 * frac
                draw.arc(ring_box, 135, end, fill=color, width=ring_w)

            # Graduations majeures.
            for i in range(10):
                ang = math.radians(135 + 27 * i)
                cx = cy = d / 2
                r1 = d / 2 - 34 * s
                r2 = r1 - (7 if i % 5 == 0 else 4) * s
                x1, y1 = cx + math.cos(ang) * r1, cy + math.sin(ang) * r1
                x2, y2 = cx + math.cos(ang) * r2, cy + math.sin(ang) * r2
                draw.line((x1, y1, x2, y2), fill=_with_alpha(self.theme.muted, 0.7), width=max(1, int(1.2 * s)))

            label_font = get_font(self.theme.font, 12 * s, "semibold")
            self._label(
                draw,
                (d / 2, d * 0.265),
                str(widget.get("label", "SPEED")),
                12 * s,
                self.theme.muted,
                u=u,
                anchor="ma",
            )
            value_font = get_font(self.theme.font, 84 * s, "semibold")
            self._text(
                draw,
                (d / 2, d * 0.475),
                self._fmt_value(value),
                value_font,
                self.theme.text,
                anchor="mm",
                u=u,
            )
            unit_font = get_font(self.theme.font, 17 * s, "semibold")
            self._text(
                draw,
                (d / 2, d * 0.655),
                unit,
                unit_font,
                self.theme.muted,
                anchor="ma",
                u=u,
            )
            return image, {"w": d, "h": d}

        # Variante compacte sans jauge.
        w, h = 300.0 * s, 140.0 * s
        image = Image.new("RGBA", (int(w), int(h)), (0, 0, 0, 0))
        draw = ImageDraw.Draw(image)
        self._panel(draw, (0, 0, w - 1, h - 1), u)
        p = 18 * s
        self._label(draw, (p, p), str(widget.get("label", "SPEED")), 12 * s, self.theme.muted, u=u)
        self._text(
            draw,
            (p, h - p - 8 * s),
            self._fmt_value(value),
            get_font(self.theme.font, 80 * s, "semibold"),
            self.theme.text,
            anchor="ls",
            u=u,
        )
        self._text(
            draw,
            (p + self._text_width(get_font(self.theme.font, 80 * s, "semibold"), self._fmt_value(value)) + 8 * s, h - p - 4 * s),
            unit,
            get_font(self.theme.font, 17 * s, "semibold"),
            self.theme.muted,
            anchor="ls",
            u=u,
        )
        return image, {"w": w, "h": h}

    # ------------------------------------------------------------------ #
    # Widget : RPM + rapport
    # ------------------------------------------------------------------ #

    def _w_rpm(
        self, widget: dict[str, Any], frame: FrameData, W: int, H: int, s: float, u: float
    ) -> tuple[Image.Image, dict[str, float]]:
        w, h = 520.0 * s, 128.0 * s
        image = Image.new("RGBA", (int(w), int(h)), (0, 0, 0, 0))
        draw = ImageDraw.Draw(image)
        self._panel(draw, (0, 0, w - 1, h - 1), u)
        p = 16 * s

        rpm = frame.value("rpm")
        max_rpm = float(widget.get("max", 8000) or 8000)
        frac = 0.0 if rpm is None else max(0.0, min(1.0, float(rpm) / max_rpm))

        gear_block = 88.0 * s
        if widget.get("show_gear", True):
            self._label(draw, (p, p), "GEAR", 10 * s, self.theme.muted, u=u, tracking=1.4)
            gear = frame.value("gear")
            gear_text = str(int(gear)) if gear else "N"
            self._text(
                draw,
                (p + gear_block / 2 - 8 * s, h * 0.50),
                gear_text,
                get_font(self.theme.font, 54 * s, "semibold"),
                self.theme.text,
                anchor="mm",
                u=u,
            )
            draw.line(
                (p + gear_block, p, p + gear_block, h - p),
                fill=_with_alpha(self.theme.line, 0.9),
                width=max(1, int(1.2 * s)),
            )
            left = p + gear_block + 20 * s
        else:
            left = p

        right = w - p
        self._label(draw, (left, p), "RPM", 10 * s, self.theme.muted, u=u, tracking=1.4)
        rpm_text = self._fmt_value(rpm)
        rpm_font = get_font(self.theme.mono, 25 * s, "semibold")
        self._text(
            draw,
            (right, p - 4 * s),
            rpm_text,
            rpm_font,
            self.theme.text,
            anchor="ra",
            u=u,
        )

        segments = max(8, min(60, int(widget.get("segments", 36))))
        bar_y = h - 34 * s
        bar_h = 12.0 * s
        gap = 3.0 * s
        bar_w = right - left
        seg_w = max(1.0, (bar_w - gap * (segments - 1)) / segments)
        for i in range(segments):
            x0 = left + i * (seg_w + gap)
            x1 = x0 + seg_w
            center = (i + 0.5) / segments
            if center <= frac:
                if center > 0.92:
                    color = self.theme.red
                elif center > 0.78:
                    color = self.theme.amber
                else:
                    color = self.theme.accent
            else:
                color = (26, 34, 44, 210)
            draw.rounded_rectangle(
                (x0, bar_y, x1, bar_y + bar_h),
                radius=max(1, int(1.5 * s)),
                fill=color,
            )

        if frac >= 0.96 and rpm is not None:
            pulse = 0.55 + 0.45 * math.sin(frame.video_t * math.pi * 8)
            draw.rounded_rectangle(
                (0, 0, w - 1, h - 1),
                radius=max(2, self.theme.radius * u),
                outline=_with_alpha(self.theme.red, 0.35 + 0.45 * pulse),
                width=max(2, int(2.0 * s)),
            )
        return image, {"w": w, "h": h}

    # ------------------------------------------------------------------ #
    # Widget : rapport seul
    # ------------------------------------------------------------------ #

    def _w_gear(
        self, widget: dict[str, Any], frame: FrameData, W: int, H: int, s: float, u: float
    ) -> tuple[Image.Image, dict[str, float]]:
        w, h = 120.0 * s, 120.0 * s
        image = Image.new("RGBA", (int(w), int(h)), (0, 0, 0, 0))
        draw = ImageDraw.Draw(image)
        self._panel(draw, (0, 0, w - 1, h - 1), u)
        self._label(draw, (w / 2, 14 * s), "GEAR", 10 * s, self.theme.muted, u=u, anchor="ma")
        gear = frame.value("gear")
        self._text(
            draw,
            (w / 2, h * 0.58),
            str(int(gear)) if gear else "N",
            get_font(self.theme.font, 62 * s, "semibold"),
            self.theme.text,
            anchor="mm",
            u=u,
        )
        return image, {"w": w, "h": h}

    # ------------------------------------------------------------------ #
    # Widget : chrono
    # ------------------------------------------------------------------ #

    def _w_lap(
        self, widget: dict[str, Any], frame: FrameData, W: int, H: int, s: float, u: float
    ) -> tuple[Image.Image, dict[str, float]]:
        show_best = bool(widget.get("show_best", True))
        show_last = bool(widget.get("show_last", True))
        show_delta = bool(widget.get("show_delta", True))
        show_sectors = bool(widget.get("show_sectors", True))
        lap = frame.lap

        w = 360.0 * s
        p = 17.0 * s
        content_w = w - 2 * p
        h = p + 20 * s + 64 * s
        if show_delta:
            h += 31 * s
        if show_sectors:
            h += 37 * s
        h += p

        image = Image.new("RGBA", (int(w), int(h)), (0, 0, 0, 0))
        draw = ImageDraw.Draw(image)
        self._panel(draw, (0, 0, w - 1, h - 1), u)

        y = p
        self._label(draw, (p, y), "LAP", 10 * s, self.theme.muted, u=u, tracking=1.5)
        lap_number = lap.number
        number_text = str(lap_number) if lap_number is not None else "—"
        if lap.total:
            number_text += f" / {lap.total}"
        self._text(
            draw,
            (p + 38 * s, y - 6 * s),
            number_text,
            get_font(self.theme.font, 22 * s, "semibold"),
            self.theme.text,
            anchor="la",
            u=u,
        )
        if lap.kind:
            kind = lap.kind.replace("_LAP", "").replace("_", " ")
            badge_font = get_font(self.theme.font, 10 * s, "semibold")
            bw = self._text_width(badge_font, kind) + 12 * s
            bx = p + 38 * s + self._text_width(get_font(self.theme.font, 22 * s, "semibold"), number_text) + 12 * s
            draw.rounded_rectangle(
                (bx, y - 3 * s, bx + bw, y + 15 * s),
                radius=5 * s,
                fill=_with_alpha(self.theme.amber, 0.16),
                outline=_with_alpha(self.theme.amber, 0.45),
                width=1,
            )
            draw.text((bx + 6 * s, y - 2 * s), kind, font=badge_font, fill=self.theme.amber)

        if show_best:
            self._label(draw, (w - p, y), "BEST", 10 * s, self.theme.muted, u=u, anchor="ra", tracking=1.5)
            self._text(
                draw,
                (w - p, y + 8 * s),
                fmt_lap(lap.best_s),
                get_font(self.theme.mono, 14 * s, "semibold"),
                self.theme.text,
                anchor="ra",
                u=u,
            )

        y += 26 * s
        self._text(
            draw,
            (p, y),
            fmt_lap(lap.current_s),
            get_font(self.theme.mono, 54 * s, "semibold"),
            self.theme.text,
            anchor="la",
            u=u,
        )
        y += 62 * s

        if show_delta:
            delta = lap.delta_s
            delta_color = (
                self.theme.muted
                if delta is None
                else self.theme.green
                if delta <= 0
                else self.theme.red
            )
            self._text(
                draw,
                (p, y),
                fmt_delta(delta),
                get_font(self.theme.mono, 25 * s, "semibold"),
                delta_color,
                anchor="la",
                u=u,
            )
            self._label(draw, (p + 104 * s, y + 5 * s), "DELTA", 9 * s, self.theme.muted, u=u, tracking=1.2)
            if show_last:
                self._text(
                    draw,
                    (w - p, y + 3 * s),
                    f"LAST  {fmt_lap(lap.last_s)}",
                    get_font(self.theme.mono, 12 * s, "regular"),
                    self.theme.muted,
                    anchor="ra",
                    u=u,
                )
            y += 31 * s

        if show_sectors:
            gap = 7 * s
            cell_w = (content_w - 2 * gap) / 3
            for idx in range(3):
                x0 = p + idx * (cell_w + gap)
                x1 = x0 + cell_w
                value = lap.sectors[idx] if idx < len(lap.sectors) else None
                best = lap.best_sectors[idx] if idx < len(lap.best_sectors) else None
                is_best = value is not None and best is not None and abs(value - best) < 0.0005
                fill = _with_alpha(self.theme.violet, 0.10) if is_best else (17, 24, 32, 205)
                draw.rounded_rectangle(
                    (x0, y, x1, y + 29 * s),
                    radius=5 * s,
                    fill=fill,
                    outline=_with_alpha(self.theme.line, 0.9),
                    width=1,
                )
                self._label(draw, (x0 + 7 * s, y + 4 * s), f"S{idx + 1}", 8 * s, self.theme.muted, u=u, tracking=1.0)
                self._text(
                    draw,
                    (x1 - 7 * s, y + 13 * s),
                    fmt_lap(value, always_minutes=False),
                    get_font(self.theme.mono, 11 * s, "semibold"),
                    self.theme.violet if is_best else self.theme.text,
                    anchor="ra",
                    u=u,
                )

        return image, {"w": w, "h": h}

    # ------------------------------------------------------------------ #
    # Widget : secteurs seuls
    # ------------------------------------------------------------------ #

    def _w_sectors(
        self, widget: dict[str, Any], frame: FrameData, W: int, H: int, s: float, u: float
    ) -> tuple[Image.Image, dict[str, float]]:
        w, h = 280.0 * s, 96.0 * s
        image = Image.new("RGBA", (int(w), int(h)), (0, 0, 0, 0))
        draw = ImageDraw.Draw(image)
        self._panel(draw, (0, 0, w - 1, h - 1), u)
        p = 14 * s
        self._label(draw, (p, p - 2 * s), "SECTEURS", 9 * s, self.theme.muted, u=u, tracking=1.4)
        gap = 6 * s
        cell_w = (w - 2 * p - 2 * gap) / 3
        y = p + 20 * s
        for idx in range(3):
            x0 = p + idx * (cell_w + gap)
            x1 = x0 + cell_w
            value = frame.lap.sectors[idx] if idx < len(frame.lap.sectors) else None
            best = frame.lap.best_sectors[idx] if idx < len(frame.lap.best_sectors) else None
            is_best = value is not None and best is not None and abs(value - best) < 0.0005
            draw.rounded_rectangle(
                (x0, y, x1, y + 38 * s),
                radius=5 * s,
                fill=_with_alpha(self.theme.violet, 0.10) if is_best else (17, 24, 32, 205),
                outline=_with_alpha(self.theme.line, 0.9),
                width=1,
            )
            self._label(draw, (x0 + 6 * s, y + 5 * s), f"S{idx + 1}", 8 * s, self.theme.muted, u=u)
            self._text(
                draw,
                (x0 + 6 * s, y + 17 * s),
                fmt_lap(value, always_minutes=False),
                get_font(self.theme.mono, 12 * s, "semibold"),
                self.theme.violet if is_best else self.theme.text,
                anchor="la",
                u=u,
            )
        return image, {"w": w, "h": h}

    # ------------------------------------------------------------------ #
    # Widget : valeurs (températures, pressions…)
    # ------------------------------------------------------------------ #

    def _w_values(
        self, widget: dict[str, Any], frame: FrameData, W: int, H: int, s: float, u: float
    ) -> tuple[Image.Image, dict[str, float]]:
        rows = widget.get("rows") or []
        p = 16.0 * s
        row_h = 33.0 * s
        header = 24.0 * s if widget.get("title") else 0.0
        w = float(widget.get("width", 285)) * s
        h = p * 2 + header + max(1, len(rows)) * row_h

        image = Image.new("RGBA", (int(w), int(h)), (0, 0, 0, 0))
        draw = ImageDraw.Draw(image)
        self._panel(draw, (0, 0, w - 1, h - 1), u)

        y = p
        if widget.get("title"):
            self._label(draw, (p, y), str(widget["title"]), 9.5 * s, self.theme.muted, u=u, tracking=1.6)
            y += header

        temp_units = (self.config.get("units") or {}).get("temp", "c")
        for idx, row in enumerate(rows):
            key = str(row.get("key") or "")
            raw = frame.value(key)
            if raw is None and key.startswith("tire_"):
                raw = frame.value(key)
            unit = str(row.get("unit") or "")
            value = raw
            if raw is not None and ("°C" in unit or unit.lower() == "c") and temp_units == "f":
                value = float(raw) * 9.0 / 5.0 + 32.0
                unit = unit.replace("°C", "°F").replace("C", "F") if unit else "°F"
            # Les seuils du preset sont exprimés dans l'unité native (°C) :
            # on les compare à la valeur brute, pas à la valeur convertie.
            color = self._threshold_color(key, raw, row)
            stale = frame.is_stale(key)

            if idx > 0:
                draw.line(
                    (p, y - 2 * s, w - p, y - 2 * s),
                    fill=_with_alpha(self.theme.line, 0.55),
                    width=1,
                )

            # Pastille de statut.
            dot_color = color if value is not None else self.theme.muted
            draw.ellipse(
                (p, y + row_h * 0.5 - 2.5 * s, p + 5 * s, y + row_h * 0.5 + 2.5 * s),
                fill=dot_color,
            )
            label = str(row.get("label") or key)
            self._label(draw, (p + 12 * s, y + 6 * s), label, 10 * s, self.theme.muted, u=u, tracking=1.0)
            decimals = int(row.get("decimals", 0) or 0)
            text = self._fmt_value(value, decimals)
            if value is None:
                text = "—"
            unit_font = get_font(self.theme.font, 9.5 * s, "semibold")
            unit_w = self._text_width(unit_font, unit) if unit else 0.0
            self._text(
                draw,
                (w - p - (unit_w + 5 * s if unit else 0), y + 7 * s),
                text,
                get_font(self.theme.mono, 20 * s, "semibold"),
                color,
                anchor="ra",
                u=u,
            )
            if unit:
                self._text(
                    draw,
                    (w - p, y + 13 * s),
                    unit,
                    unit_font,
                    self.theme.muted,
                    anchor="ra",
                    u=u,
                )
            if stale and value is not None:
                self._text(
                    draw,
                    (w - p - 2 * s, y - 3 * s),
                    "·",
                    get_font(self.theme.font, 16 * s, "bold"),
                    self.theme.amber,
                    anchor="ra",
                    u=u,
                )
            y += row_h

        return image, {"w": w, "h": h}

    # ------------------------------------------------------------------ #
    # Widget : mini-carte
    # ------------------------------------------------------------------ #

    def _w_map(
        self, widget: dict[str, Any], frame: FrameData, W: int, H: int, s: float, u: float
    ) -> tuple[Image.Image, dict[str, float]]:
        size = float(widget.get("size", 0.235) or 0.235) * H
        size = max(90 * u, size * float(widget.get("scale", 1.0) or 1.0))
        image = Image.new("RGBA", (int(size), int(size)), (0, 0, 0, 0))
        draw = ImageDraw.Draw(image)
        self._panel(draw, (0, 0, size - 1, size - 1), u)
        p = 15.0 * s
        self._label(draw, (p, p), str(widget.get("title", "CIRCUIT")), 9.5 * s, self.theme.muted, u=u, tracking=1.5)

        area = (p, p + 22 * s, size - p, size - p - 16 * s)
        aw, ah = area[2] - area[0], area[3] - area[1]
        points = frame.timeline.track_points
        if not points:
            self._text(
                draw,
                (size / 2, size / 2),
                "pas de tracé",
                get_font(self.theme.font, 11 * s, "regular"),
                self.theme.muted,
                anchor="mm",
                u=u,
            )
            return image, {"w": size, "h": size}

        projection = self._get_projection(points, aw, ah, area[0], area[1], widget)
        if projection is None:
            return image, {"w": size, "h": size}
        project, xy_points = projection

        # Halo du tracé pour la lisibilité.
        closed = xy_points + [xy_points[0]] if len(xy_points) > 2 else xy_points
        draw.line(closed, fill=(0, 0, 0, 150), width=max(3, int(5.5 * s)), joint="curve")
        draw.line(closed, fill=_with_alpha(self.theme.muted, 0.95), width=max(2, int(2.8 * s)), joint="curve")

        # Traînée GPS parcourue : dessinée par-dessus le tracé complet.
        if widget.get("trail"):
            trace = frame.timeline.trace_slice(frame.telemetry_t)
            if len(trace) >= 2:
                pts = [project(lat, lon) for lat, lon in trace]
                if len(pts) > 2:
                    draw.line(
                        pts,
                        fill=_with_alpha(self.theme.accent, 0.72),
                        width=max(1, int(2.2 * s)),
                        joint="curve",
                    )

        # Ligne de départ/arrivée.
        if len(xy_points) >= 2:
            x0, y0 = xy_points[0]
            x1, y1 = xy_points[1]
            dx, dy = x1 - x0, y1 - y0
            norm = math.hypot(dx, dy) or 1.0
            nx, ny = -dy / norm, dx / norm
            tick = 7 * s
            draw.line(
                (x0 - nx * tick, y0 - ny * tick, x0 + nx * tick, y0 + ny * tick),
                fill=self.theme.green,
                width=max(2, int(2.2 * s)),
            )

        pos = frame.position
        if pos is not None:
            px, py = project(pos[0], pos[1])
            radius = 8 * s
            draw.ellipse(
                (px - radius * 2.0, py - radius * 2.0, px + radius * 2.0, py + radius * 2.0),
                fill=_with_alpha(self.theme.accent, 0.18),
            )
            draw.ellipse(
                (px - radius, py - radius, px + radius, py + radius),
                fill=self.theme.accent,
                outline=(255, 255, 255, 235),
                width=max(1, int(1.6 * s)),
            )

        track = frame.timeline.session.track_name
        if track:
            if len(track) > 30:
                track = track[:29] + "…"
            self._text(
                draw,
                (size / 2, size - 12 * s),
                track,
                get_font(self.theme.font, 8.5 * s, "regular"),
                _with_alpha(self.theme.muted, 0.9),
                anchor="ms",
                u=u,
            )
        return image, {"w": size, "h": size}

    def _get_projection(
        self,
        points: list[tuple[float, float]],
        aw: float,
        ah: float,
        ox: float,
        oy: float,
        widget: dict[str, Any],
    ):
        key = (
            len(points),
            round(points[0][0], 6),
            round(points[-1][1], 6),
            int(aw),
            int(ah),
            widget.get("id"),
        )
        cached = self._map_cache.get(key)
        if cached is not None:
            return cached

        lats = np.array([p[0] for p in points], dtype=float)
        lons = np.array([p[1] for p in points], dtype=float)
        lat_mean = float(np.mean(lats))
        lon_mean = float(np.mean(lons))
        lat0 = math.radians(lat_mean)
        xs = (lons - lon_mean) * math.cos(lat0)
        ys = -(lats - lat_mean)
        span_x = float(np.max(xs) - np.min(xs)) or 1.0
        span_y = float(np.max(ys) - np.min(ys)) or 1.0
        scale = min(aw / span_x, ah / span_y) * 0.88
        cx = ox + aw / 2
        cy = oy + ah / 2
        mx = float(np.mean(xs))
        my = float(np.mean(ys))

        def project(lat: float, lon: float) -> tuple[float, float]:
            x = (lon - lon_mean) * math.cos(lat0)
            y = -(lat - lat_mean)
            return cx + (x - mx) * scale, cy + (y - my) * scale

        xy_points = [project(lat, lon) for lat, lon in points]
        result = (project, xy_points)
        self._map_cache[key] = result
        return result

    # ------------------------------------------------------------------ #
    # Widget : barres (papillon, frein, pression…)
    # ------------------------------------------------------------------ #

    def _w_bars(
        self, widget: dict[str, Any], frame: FrameData, W: int, H: int, s: float, u: float
    ) -> tuple[Image.Image, dict[str, float]]:
        rows = widget.get("rows") or []
        w = float(widget.get("width", 300)) * s
        p = 16 * s
        row_h = 31 * s
        header = 22 * s if widget.get("title") else 0
        h = p * 2 + header + max(1, len(rows)) * row_h
        image = Image.new("RGBA", (int(w), int(h)), (0, 0, 0, 0))
        draw = ImageDraw.Draw(image)
        self._panel(draw, (0, 0, w - 1, h - 1), u)
        y = p
        if widget.get("title"):
            self._label(draw, (p, y), str(widget["title"]), 9.5 * s, self.theme.muted, u=u, tracking=1.5)
            y += header
        for row in rows:
            key = str(row.get("key") or "")
            value = frame.value(key)
            vmax = float(row.get("max", 100) or 100)
            frac = 0.0 if value is None else max(0.0, min(1.0, float(value) / vmax))
            self._label(draw, (p, y), str(row.get("label") or key), 9 * s, self.theme.muted, u=u, tracking=1.0)
            unit = str(row.get("unit") or "")
            self._text(
                draw,
                (w - p, y - 1 * s),
                self._fmt_value(value, int(row.get("decimals", 0) or 0)) + (f" {unit}" if unit else ""),
                get_font(self.theme.mono, 10.5 * s, "regular"),
                self.theme.text,
                anchor="ra",
                u=u,
            )
            bar_y = y + 15 * s
            draw.rounded_rectangle(
                (p, bar_y, w - p, bar_y + 7 * s),
                radius=3 * s,
                fill=(26, 34, 44, 220),
            )
            if frac > 0:
                draw.rounded_rectangle(
                    (p, bar_y, p + (w - 2 * p) * frac, bar_y + 7 * s),
                    radius=3 * s,
                    fill=parse_color(row.get("color", "#3DD6F5")),
                )
            y += row_h
        return image, {"w": w, "h": h}

    # ------------------------------------------------------------------ #
    # Widget : texte libre
    # ------------------------------------------------------------------ #

    def _w_text(
        self, widget: dict[str, Any], frame: FrameData, W: int, H: int, s: float, u: float
    ) -> tuple[Image.Image, dict[str, float]]:
        session = frame.timeline.session
        text = str(widget.get("text", "")).format(
            track=session.track_name,
            vehicle=session.vehicle,
            session=os.path.basename(session.path),
        )
        sub = str(widget.get("sub", "")).format(
            track=session.track_name,
            vehicle=session.vehicle,
            session=os.path.basename(session.path),
        )
        size = float(widget.get("size", 16) or 16) * s
        font = get_font(self.theme.font, size, "semibold")
        sub_font = get_font(self.theme.font, size * 0.72, "regular")
        tw = self._text_width(font, text)
        sw = self._text_width(sub_font, sub) if sub else 0
        p = 14 * s
        w = max(tw, sw) + p * 2
        h = p * 2 + size * 1.25 + (size * 0.95 if sub else 0)
        image = Image.new("RGBA", (int(math.ceil(w)), int(math.ceil(h))), (0, 0, 0, 0))
        draw = ImageDraw.Draw(image)
        if widget.get("panel", False):
            self._panel(draw, (0, 0, w - 1, h - 1), u)
        color = parse_color(widget.get("color", "#E8EEF5"))
        self._text(draw, (p, p), text, font, color, anchor="la", u=u)
        if sub:
            self._text(
                draw,
                (p, p + size * 1.28),
                sub,
                sub_font,
                self.theme.muted,
                anchor="la",
                u=u,
            )
        return image, {"w": math.ceil(w), "h": math.ceil(h)}

    # ------------------------------------------------------------------ #
    # Widget : timecode de contrôle
    # ------------------------------------------------------------------ #

    def _w_timecode(
        self, widget: dict[str, Any], frame: FrameData, W: int, H: int, s: float, u: float
    ) -> tuple[Image.Image, dict[str, float]]:
        font = get_font(self.theme.mono, 12 * s, "regular")
        vid = _fmt_tc(frame.video_t)
        tel = _fmt_tc(frame.telemetry_t)
        text = f"VID {vid}   TEL {tel}"
        tw = self._text_width(font, text)
        w = tw + 24 * s
        h = 30 * s
        image = Image.new("RGBA", (int(w), int(h)), (0, 0, 0, 0))
        draw = ImageDraw.Draw(image)
        draw.rounded_rectangle(
            (0, 0, w - 1, h - 1),
            radius=6 * s,
            fill=(0, 0, 0, 185),
            outline=_with_alpha(self.theme.amber, 0.6),
            width=1,
        )
        draw.text((12 * s, 8 * s), text, font=font, fill=self.theme.amber)
        return image, {"w": w, "h": h}

    def _draw_debug(self, image: Image.Image, frame: FrameData, W: int, H: int, u: float) -> None:
        # Bandeau discret en bas au centre : vitesse, rpm, écart de synchro.
        font = get_font(self.theme.mono, 12 * u, "regular")
        speed = frame.value("speed_kmh")
        rpm = frame.value("rpm")
        units = (self.config.get("units") or {}).get("speed", "kmh")
        if speed is not None and units == "mph":
            speed = float(speed) * 0.621371
        unit_label = "mph" if units == "mph" else "km/h"
        text = f"VID {_fmt_tc(frame.video_t)}  TEL {_fmt_tc(frame.telemetry_t)}  "
        text += f"{int(speed) if speed is not None else '—'} {unit_label}  "
        text += f"{int(rpm) if rpm is not None else '—'} rpm"
        tw = self._text_width(font, text)
        pad = 12 * u
        w = tw + pad * 2
        h = 28 * u
        x = (W - w) / 2
        y = H - h - 14 * u
        draw = ImageDraw.Draw(image)
        draw.rounded_rectangle(
            (x, y, x + w, y + h),
            radius=6 * u,
            fill=(0, 0, 0, 170),
            outline=_with_alpha(self.theme.amber, 0.45),
            width=1,
        )
        draw.text((x + pad, y + 7 * u), text, font=font, fill=self.theme.amber)

    def _draw_error(self, image: Image.Image, widget: dict[str, Any], exc: Exception, u: float) -> None:
        draw = ImageDraw.Draw(image)
        text = f"widget {widget.get('id') or widget.get('type')} : {exc}"
        draw.rectangle((0, 0, min(image.width, 700), 24), fill=(120, 20, 20, 220))
        draw.text((6, 4), text[:100], font=get_font(self.theme.mono, 12 * u), fill=(255, 255, 255, 255))


def _fmt_tc(seconds: float) -> str:
    seconds = max(0.0, seconds)
    m = int(seconds // 60)
    s = seconds - m * 60
    return f"{m:02d}:{s:06.3f}"
