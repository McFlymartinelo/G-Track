"""Configuration du rendu : preset JSON/YAML, thème, widgets, seuils."""

from __future__ import annotations

import copy
import json
import os
from typing import Any

try:
    import yaml  # type: ignore
except Exception:  # pragma: no cover - YAML optionnel
    yaml = None


DEFAULT_CONFIG: dict[str, Any] = {
    "version": 1,
    "name": "G-Track circuit day",
    "video": {
        "width": None,          # null = résolution source
        "height": None,
        "fps": None,            # null = fps source
        "encoder": "auto",      # auto | libx264 | h264_nvenc | h264_qsv | h264_amf | h264_videotoolbox
        "quality": 20,          # CRF (x264) / CQ (nvenc) / global_quality (qsv)
        "preset": "medium",
        "audio": "aac",         # aac | copy | none
    },
    "data": {
        "speed_source": "auto",  # auto | gnss | obd
        "stale_after_s": 3.0,
    },
    "sync": {
        # « offset » par défaut : un preset reste réutilisable sur une autre
        # vidéo. L'UI bascule en « marker » dès que l'on pose le repère du clap.
        "mode": "offset",        # marker | offset | metadata | anchors
        "marker_label": "TOP_SYNCHRO",
        "video_marker_time": 0.0,
        "offset_s": 0.0,
        "anchors": [],           # [[video_s, telemetry_s], ...] si mode=anchors
    },
    "units": {
        "speed": "kmh",          # kmh | mph
        "temp": "c",             # c | f
    },
    "theme": {
        "font": "bahnschrift",
        "mono": "consolas",
        "text": "#E8EEF5",
        "muted": "#7D8DA0",
        "accent": "#3DD6F5",
        "green": "#31D0AA",
        "amber": "#FFB020",
        "red": "#FF4136",
        "violet": "#A98BFF",
        "panel": "#070A0ED9",
        "panel_alt": "#0E1319E6",
        "line": "#26313D",
        "radius": 14,
        "shadow": True,
    },
    "thresholds": {
        "oil_temp_c": {"warn": 110, "alert": 115, "direction": "high"},
        "water_temp_c": {"warn": 100, "alert": 105, "direction": "high"},
        "gearbox_oil_temp_c": {"warn": 115, "alert": 125, "direction": "high"},
        "tire_t_fl_c": {"warn": 85, "alert": 95, "direction": "high"},
        "tire_t_fr_c": {"warn": 85, "alert": 95, "direction": "high"},
        "tire_t_rl_c": {"warn": 85, "alert": 95, "direction": "high"},
        "tire_t_rr_c": {"warn": 85, "alert": 95, "direction": "high"},
        "oil_pressure_bar": {"warn": 2.0, "alert": 1.2, "direction": "low"},
        "batt_v": {"warn": 12.2, "alert": 11.5, "direction": "low"},
    },
    "widgets": [
        {
            "id": "speed",
            "type": "speed",
            "anchor": "bottom-left",
            "pos": [0.045, 0.945],
            "scale": 1.0,
            "max": 300,
            "gauge": True,
            "unit": "auto",
            "label": "SPEED",
        },
        {
            "id": "rpm",
            "type": "rpm",
            "anchor": "bottom-center",
            "pos": [0.50, 0.955],
            "scale": 1.0,
            "max": 8000,
            "segments": 36,
            "show_gear": True,
        },
        {
            "id": "lap",
            "type": "lap",
            "anchor": "top-left",
            "pos": [0.030, 0.040],
            "scale": 1.0,
            "show_best": True,
            "show_last": True,
            "show_delta": True,
            "show_sectors": True,
        },
        {
            "id": "temps",
            "type": "values",
            "anchor": "top-right",
            "pos": [0.970, 0.040],
            "scale": 1.0,
            "title": "TEMPERATURES",
            "rows": [
                {"key": "oil_temp_c", "label": "OIL", "unit": "°C", "decimals": 0},
                {"key": "water_temp_c", "label": "WATER", "unit": "°C", "decimals": 0},
                {"key": "gearbox_oil_temp_c", "label": "GBOX", "unit": "°C", "decimals": 0},
            ],
        },
        {
            "id": "map",
            "type": "map",
            "anchor": "bottom-right",
            "pos": [0.970, 0.955],
            "scale": 1.0,
            "size": 0.235,
            "title": "CIRCUIT",
            "trail": False,
        },
    ],
}

# Fusion récursive mais simple : les listes sont remplacées, pas concaténées.


def deep_merge(base: dict[str, Any], override: dict[str, Any]) -> dict[str, Any]:
    out = copy.deepcopy(base)
    for key, value in override.items():
        if isinstance(value, dict) and isinstance(out.get(key), dict):
            out[key] = deep_merge(out[key], value)
        else:
            out[key] = copy.deepcopy(value)
    return out


def default_config() -> dict[str, Any]:
    return copy.deepcopy(DEFAULT_CONFIG)


def load_config(path: str | None) -> dict[str, Any]:
    if not path:
        return default_config()
    with open(path, "r", encoding="utf-8-sig") as fh:
        text = fh.read()
    ext = os.path.splitext(path)[1].lower()
    if ext in (".yaml", ".yml"):
        if yaml is None:
            raise RuntimeError("PyYAML n'est pas installé ; utilisez un preset JSON.")
        data = yaml.safe_load(text) or {}
    else:
        data = json.loads(text)
    if not isinstance(data, dict):
        raise ValueError("Le preset doit être un objet JSON/YAML.")
    return deep_merge(DEFAULT_CONFIG, data)


def save_config(config: dict[str, Any], path: str) -> None:
    os.makedirs(os.path.dirname(os.path.abspath(path)) or ".", exist_ok=True)
    if path.lower().endswith((".yaml", ".yml")) and yaml is not None:
        with open(path, "w", encoding="utf-8") as fh:
            yaml.safe_dump(config, fh, sort_keys=False, allow_unicode=True)
    else:
        with open(path, "w", encoding="utf-8") as fh:
            json.dump(config, fh, ensure_ascii=False, indent=2)
            fh.write("\n")


def widget_by_id(config: dict[str, Any], widget_id: str) -> dict[str, Any] | None:
    for widget in config.get("widgets", []):
        if widget.get("id") == widget_id:
            return widget
    return None


def threshold_for(config: dict[str, Any], key: str, row: dict[str, Any] | None = None) -> dict[str, Any]:
    """Seuil effectif : surcharge du widget > preset > défaut global."""
    merged: dict[str, Any] = {}
    base = (DEFAULT_CONFIG.get("thresholds") or {}).get(key, {})
    own = (config.get("thresholds") or {}).get(key, {})
    if isinstance(base, dict):
        merged.update(base)
    if isinstance(own, dict):
        merged.update(own)
    if row:
        for field in ("warn", "alert", "direction"):
            if row.get(field) is not None:
                merged[field] = row[field]
    return merged


# --------------------------------------------------------------------------- #
# Seuils hérités du header JSONL G-Track
# --------------------------------------------------------------------------- #


def merge_header_thresholds(config: dict[str, Any], header: dict[str, Any]) -> dict[str, Any]:
    """Ajoute les seuils du log (``{"min": x, "max": y}``) au preset.

    L'application Android ne stocke qu'une alerte haute par grandeur
    (huile 115 °C, eau 105 °C, boîte 125 °C). On en déduit warn = alerte - 5.
    """
    out = copy.deepcopy(config)
    raw = ((header.get("config") or {}).get("thresholds") or {}) if header else {}
    if not isinstance(raw, dict):
        return out
    thresholds = out.setdefault("thresholds", {})
    # Grandeurs où c'est la borne basse qui est critique.
    low_keys = {
        "oil_pressure_bar",
        "fuel_pressure_bar",
        "batt_v",
        "battery_v",
        "batt_soc_pct",
    }
    for key, value in raw.items():
        if not isinstance(value, dict):
            continue
        current = thresholds.get(key)
        if isinstance(current, dict) and current.get("warn") is not None:
            continue
        mx = value.get("max")
        mn = value.get("min")
        try:
            mx_f = float(mx) if mx is not None else None
            mn_f = float(mn) if mn is not None else None
        except (TypeError, ValueError):
            continue

        if key in low_keys and mn_f is not None:
            # Pression d'huile : alerte basse ; la borne haute est une valeur
            # nominale, pas un seuil d'alerte.
            span = (mx_f - mn_f) if (mx_f is not None and mx_f > mn_f) else 0.0
            thresholds[key] = {
                "warn": round(mn_f + max(0.2, span * 0.12), 3),
                "alert": mn_f,
                "direction": "low",
            }
        elif mx_f is not None:
            thresholds[key] = {
                "warn": round(mx_f - 5, 3),
                "alert": mx_f,
                "direction": "high",
            }
        elif mn_f is not None:
            thresholds[key] = {
                "warn": round(mn_f + 0.3, 3),
                "alert": mn_f,
                "direction": "low",
            }
    return out
