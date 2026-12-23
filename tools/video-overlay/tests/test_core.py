from __future__ import annotations

import json
import math
import os
import tempfile
import unittest

from gtrack_overlay.config import deep_merge, default_config, merge_header_thresholds
from gtrack_overlay.telemetry import Series, TelemetrySession
from gtrack_overlay.timeline import Timeline
from gtrack_overlay.sync import TimeMap, build_time_map


class SeriesTest(unittest.TestCase):
    def test_linear_interpolation(self) -> None:
        s = Series([(0, 0), (1, 10), (2, 20)])
        self.assertAlmostEqual(s.value_at(0.5), 5.0)
        self.assertAlmostEqual(s.value_at(1.5), 15.0)
        self.assertIsNone(s.value_at(-1))

    def test_hold_on_gap(self) -> None:
        s = Series([(0, 0), (1, 10), (5, 50)], max_gap=0.5, stale_after=3)
        sample = s.sample(1.5)
        self.assertEqual(sample.value, 10.0)
        self.assertGreater(sample.age, 0)

    def test_step(self) -> None:
        s = Series([(0, 3), (1, 4)], step=True)
        self.assertEqual(s.value_at(0.99), 3)
        self.assertEqual(s.value_at(1.0), 4)


def _write_session(path: str, *, marker: bool = True) -> None:
    lines = [
        {
            "type": "session_header",
            "schema_version": 1,
            "session_id": "test",
            "epoch_ms": 1_700_000_000_000,
            "vehicle": {"brand": "Alpine", "model": "A110", "preset_id": "test"},
            "track": {"name": "Circuit test", "id": "test", "sector_lines": 3},
            "config": {"thresholds": {"oil_pressure_bar": {"min": 1.2, "max": 6}}},
        }
    ]
    # 100 s de GNSS à 10 Hz, 100 km/h, ligne droite.
    for i in range(0, 1001):
        t = i / 10.0
        lines.append(
            {
                "type": "gnss",
                "epoch_ms": 1_700_000_000_000 + int(t * 1000),
                "elapsed_ms": int(t * 1000),
                "lat": 45.0 + t * 0.0001,
                "lon": 5.0,
                "speed_kmh": 100.0,
                "heading_deg": 0,
                "fix_ok": True,
            }
        )
        if i % 2 == 0:
            lines.append(
                {
                    "type": "obd",
                    "epoch_ms": 1_700_000_000_000 + int(t * 1000),
                    "elapsed_ms": int(t * 1000),
                    "values": {
                        "speed_kmh": 100.0,
                        "rpm": 5000 + i,
                        "gear": 4,
                        "oil_temp_c": 90.0,
                        "water_temp_c": 85.0,
                        "oil_pressure_bar": 4.0,
                    },
                }
            )
    for number, end in ((1, 50.0), (2, 100.0)):
        lines.append(
            {
                "type": "lap",
                "epoch_ms": 1_700_000_000_000 + int(end * 1000),
                "elapsed_ms": int(end * 1000),
                "lap_number": number,
                "duration_ms": 50_000,
                "sectors_ms": [16_000, 17_000, 17_000],
                "kind": "FLYING_LAP",
                "valid_for_best": True,
            }
        )
    if marker:
        lines.append(
            {
                "type": "marker",
                "epoch_ms": 1_700_000_000_000 + 5000,
                "elapsed_ms": 5000,
                "label": "TOP_SYNCHRO",
            }
        )
    with open(path, "w", encoding="utf-8") as fh:
        for line in lines:
            fh.write(json.dumps(line, ensure_ascii=False) + "\n")


class TimelineTest(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = tempfile.TemporaryDirectory()
        self.path = os.path.join(self.tmp.name, "session.jsonl")
        _write_session(self.path)
        self.session = TelemetrySession(self.path)
        self.config = default_config()
        self.config["sync"]["video_marker_time"] = 5.0
        self.timeline = Timeline(self.session, self.config, {"duration": 120})

    def tearDown(self) -> None:
        self.tmp.cleanup()

    def test_parse(self) -> None:
        self.assertEqual(len(self.session.laps), 2)
        self.assertEqual(self.session.marker().label, "TOP_SYNCHRO")
        self.assertAlmostEqual(self.session.marker().t, 5.0)
        self.assertAlmostEqual(self.session.channels["rpm"].value_at(10), 5100, places=0)

    def test_sync(self) -> None:
        self.assertAlmostEqual(self.timeline.time_map.to_telemetry(5.0), 5.0)
        self.assertAlmostEqual(self.timeline.time_map.to_telemetry(15.0), 15.0)

    def test_lap_state(self) -> None:
        lap = self.timeline.frame(25).lap
        self.assertEqual(lap.number, 1)
        self.assertAlmostEqual(lap.current_s, 25.0)
        self.assertIsNone(lap.best_s)
        self.assertAlmostEqual(lap.sectors[0], 16.0)
        self.assertIsNone(lap.sectors[1])
        self.assertIsNone(lap.sectors[2])

    def test_lap_after_completion(self) -> None:
        lap = self.timeline.frame(60).lap
        self.assertEqual(lap.number, 2)
        self.assertAlmostEqual(lap.current_s, 10.0)
        self.assertAlmostEqual(lap.last_s, 50.0)
        self.assertAlmostEqual(lap.best_s, 50.0)
        self.assertIsNotNone(lap.delta_s)
        self.assertLess(abs(lap.delta_s or 1), 0.05)

    def test_sector_reveal(self) -> None:
        lap = self.timeline.frame(34).lap
        self.assertAlmostEqual(lap.sectors[0], 16.0)
        self.assertAlmostEqual(lap.sectors[1], 17.0)
        self.assertIsNone(lap.sectors[2])

    def test_zero_sectors_are_unknown(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            path = os.path.join(tmp, "s.jsonl")
            _write_session(path)
            # Injecte un tour dont les secteurs valent 0 (non renseignés).
            with open(path, "a", encoding="utf-8") as fh:
                fh.write(
                    json.dumps(
                        {
                            "type": "lap",
                            "elapsed_ms": 130000,
                            "lap_number": 3,
                            "duration_ms": 30000,
                            "sectors_ms": [0, 0, 0],
                        }
                    )
                    + "\n"
                )
            session = TelemetrySession(path)
            lap = next(l for l in session.laps if l.number == 3)
            self.assertEqual(lap.sectors, [None, None, None])

    def test_position(self) -> None:
        pos = self.timeline.position_at(10)
        self.assertIsNotNone(pos)
        assert pos is not None
        self.assertAlmostEqual(pos[0], 45.001, places=4)

    def test_last_lap_in_progress(self) -> None:
        lap = self.timeline.frame(110).lap
        self.assertEqual(lap.number, 3)
        self.assertAlmostEqual(lap.current_s, 10.0)


class SyncTest(unittest.TestCase):
    def test_anchors_are_exact(self) -> None:
        tm = TimeMap([(10, 100), (20, 300)])
        self.assertAlmostEqual(tm.to_telemetry(15), 200)
        self.assertAlmostEqual(tm.to_telemetry(10), 100)
        self.assertAlmostEqual(tm.to_telemetry(20), 300)
        self.assertAlmostEqual(tm.to_video(200), 15)

    def test_single_anchor(self) -> None:
        tm = TimeMap([(12, 48)])
        self.assertAlmostEqual(tm.to_telemetry(15), 51)
        self.assertAlmostEqual(tm.to_telemetry(10), 46)

    def test_marker_and_offset(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            path = os.path.join(tmp, "s.jsonl")
            _write_session(path)
            session = TelemetrySession(path)
            config = default_config()
            config["sync"].update(
                {"mode": "marker", "video_marker_time": 12.0, "offset_s": 0.25}
            )
            tm = build_time_map(session, config)
            self.assertEqual(tm.mode, "marker")
            self.assertAlmostEqual(tm.to_telemetry(12.0), 5.25)

    def test_missing_marker_falls_back(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            path = os.path.join(tmp, "s.jsonl")
            _write_session(path, marker=False)
            session = TelemetrySession(path)
            config = default_config()
            config["sync"].update(
                {"mode": "marker", "video_marker_time": 12.0, "offset_s": 1.5}
            )
            tm = build_time_map(session, config)
            self.assertEqual(tm.mode, "offset")
            self.assertTrue(tm.warnings)
            self.assertAlmostEqual(tm.to_telemetry(10), 11.5)


class CsvTest(unittest.TestCase):
    def test_dashware_csv(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            path = os.path.join(tmp, "session.csv")
            with open(path, "w", encoding="utf-8", newline="") as fh:
                fh.write(
                    "timestamp_ms,speed_kmh,rpm,water_temp_c,oil_temp_c,latitude,longitude\n"
                    "1700000000000,100,5000,85,95,45.0,5.0\n"
                    "1700000000100,110,5200,86,96,45.0001,5.0\n"
                )
            session = TelemetrySession(path)
            self.assertEqual(session.records, 2)
            self.assertAlmostEqual(session.channels["speed_kmh"].value_at(0.05), 105.0)
            self.assertEqual(len(session.gnss_t), 2)
            self.assertIsNone(session.marker())
            self.assertTrue(session.warnings)

            from gtrack_overlay.timeline import _default_circuits_path, load_track_points

            points, source = load_track_points(session, _default_circuits_path())
            self.assertEqual(source, "session-gps")
            self.assertEqual(len(points), 2)


class RenderSmokeTest(unittest.TestCase):
    def test_render_default_widgets(self) -> None:
        from gtrack_overlay.render import Renderer

        with tempfile.TemporaryDirectory() as tmp:
            path = os.path.join(tmp, "s.jsonl")
            _write_session(path)
            session = TelemetrySession(path)
            config = default_config()
            timeline = Timeline(session, config, {"duration": 120})
            renderer = Renderer(config)
            image, boxes = renderer.render(timeline.frame(60), 640, 360)
            self.assertEqual(image.size, (640, 360))
            self.assertEqual(len(boxes), 5)
            self.assertEqual(image.mode, "RGBA")
            # L'overlay doit rester transparent hors widgets.
            alpha = image.getchannel("A")
            self.assertEqual(alpha.getpixel((320, 180)), 0)


class ConfigTest(unittest.TestCase):
    def test_deep_merge(self) -> None:
        cfg = deep_merge(default_config(), {"theme": {"accent": "#000000"}})
        self.assertEqual(cfg["theme"]["accent"], "#000000")
        self.assertEqual(cfg["theme"]["text"], default_config()["theme"]["text"])

    def test_low_threshold_from_header(self) -> None:
        cfg = merge_header_thresholds(default_config(), {"config": {"thresholds": {"oil_pressure_bar": {"min": 1.2, "max": 6}}}})
        th = cfg["thresholds"]["oil_pressure_bar"]
        self.assertEqual(th["direction"], "low")
        self.assertAlmostEqual(th["alert"], 1.2)
        self.assertGreater(th["warn"], 1.2)

    def test_high_threshold_from_header(self) -> None:
        cfg = merge_header_thresholds(default_config(), {"config": {"thresholds": {"water_temp_c": {"min": 0, "max": 105}}}})
        th = cfg["thresholds"]["water_temp_c"]
        self.assertEqual(th["direction"], "high")
        self.assertAlmostEqual(th["alert"], 105)
        self.assertAlmostEqual(th["warn"], 100)


if __name__ == "__main__":
    unittest.main()
