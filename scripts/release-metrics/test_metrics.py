import json
import subprocess
import unittest
from unittest.mock import patch

import measure
import update_notes


class ProbeTests(unittest.TestCase):
    @patch("measure.adb")
    def test_fresh_process_and_matching_version(self, adb):
        adb.side_effect = ["", "INSTRUMENTATION_RESULT: probe=3.5.0 1234567 1001\nINSTRUMENTATION_CODE: -1"]
        self.assertEqual(measure.launch("3.5.0"), 1.234567)
        self.assertEqual(adb.call_args_list[0].args, ("shell", "am", "force-stop", measure.PACKAGE))

    @patch("measure.adb")
    def test_version_mismatch_aborts_measurement(self, adb):
        adb.side_effect = ["", "INSTRUMENTATION_RESULT: probe=3.5.0 1234567 1001\nINSTRUMENTATION_CODE: -1"]
        with self.assertRaises(ValueError):
            measure.launch("3.5.1")

    @patch("measure.sys.stderr")
    @patch("measure.adb")
    def test_blocked_main_thread_is_unsuccessful(self, adb, stderr):
        for response, successful in [(5000, True), (5001, False), (20000, False)]:
            adb.side_effect = ["", f"INSTRUMENTATION_RESULT: probe=3.5.0 1000 {response}\nINSTRUMENTATION_CODE: -1"]
            self.assertEqual(measure.launch("3.5.0") is not None, successful)

    @patch("measure.sys.stderr")
    @patch("measure.time.sleep")
    @patch("measure.adb")
    def test_settle_waits_until_the_load_drops_below_the_core_count(self, adb, sleep, stderr):
        adb.side_effect = ["", "2", "7.10 3.00 1.00 2/900 1", "2.00 2.90 1.00 1/900 1", "1.99 2.80 1.00 1/900 1"]
        measure.settle()
        self.assertEqual(sleep.call_count, 2)

    @patch("measure.sys.stderr")
    @patch("measure.time.sleep")
    @patch("measure.time.monotonic", side_effect=[0, 100, measure.SETTLE_TIMEOUT + 1])
    @patch("measure.adb")
    def test_settle_gives_up_after_its_limit(self, adb, monotonic, sleep, stderr):
        adb.side_effect = ["", "2"] + ["7.10 7.00 7.00 2/900 1"] * 2
        measure.settle()
        self.assertEqual(sleep.call_count, 1)

    @patch("measure.sys.stderr")
    @patch("measure.adb")
    def test_failed_callback_and_crash_have_no_timing(self, adb, stderr):
        adb.side_effect = [
            "", "INSTRUMENTATION_RESULT: probe=3.5.0 1000 1001\nINSTRUMENTATION_CODE: 0",
            "", "INSTRUMENTATION_RESULT: shortMsg=Process crashed.\nINSTRUMENTATION_CODE: 0",
        ]
        self.assertIsNone(measure.launch("3.5.0"))
        self.assertIsNone(measure.launch("3.5.0"))

    @patch("measure.adb", side_effect=subprocess.TimeoutExpired("adb", 180))
    def test_timeout_invalidates_the_run(self, adb):
        with self.assertRaises(subprocess.TimeoutExpired):
            measure.launch("3.5.0")

    def test_failures_count_toward_stability_only(self):
        report = measure.report(1024, [2, 6, None, 1, 10], "33", "x86_64")
        self.assertIn("1.00 KiB (1,024 bytes)", report)
        self.assertIn("4.0 ms (middle half: 1.8 to 7.0 ms)", report)
        self.assertIn("4/5 launches", report)

    def test_one_successful_launch_has_no_spread(self):
        self.assertIn("6.0 ms (middle half: 6.0 to 6.0 ms)", measure.report(1024, [6, None], "33", "x86_64"))

    def test_no_report_for_missing_measurements(self):
        for size, samples in [(0, [1]), (-1, [1]), (10, []), (10, [None])]:
            with self.assertRaises(ValueError):
                measure.report(size, samples, "33", "x86_64")


class NotesTests(unittest.TestCase):
    def test_rerun_preserves_hand_written_notes(self):
        first = update_notes.merge_notes("## Changes\r\n* A", "old", "url")
        notes = update_notes.merge_notes(first + "\nMore changes", "new", "url")
        self.assertTrue(notes.startswith("## Changes\r\n* A"))
        self.assertTrue(notes.endswith("\nMore changes"))
        self.assertNotIn("old", notes)
        self.assertEqual(notes.count("new"), 1)
        self.assertEqual(update_notes.merge_notes(notes, "new", "url"), notes)

    def test_rejects_empty_report_and_damaged_markers(self):
        start, end = update_notes.START, update_notes.END
        for notes in [start, end, end + start, start + start + end]:
            with self.assertRaises(ValueError):
                update_notes.merge_notes(notes, "results", "url")
        with self.assertRaises(ValueError):
            update_notes.merge_notes("changes", " ", "url")

    @patch.dict("os.environ", {"REPORT": "measurements", "GITHUB_REPOSITORY": "prebid/repo",
                               "GITHUB_REF_NAME": "3.5.0", "GITHUB_SHA": "abc", "RELEASE_ID": "123"})
    @patch("update_notes.subprocess.run")
    @patch("update_notes.subprocess.check_output")
    def test_only_patches_the_matching_release_body(self, read, write):
        read.return_value = json.dumps({"tag_name": "3.5.1", "body": "news"})
        with self.assertRaises(ValueError):
            update_notes.main()
        write.assert_not_called()
        read.return_value = json.dumps({"tag_name": "3.5.0", "body": "news"})
        update_notes.main()
        self.assertIn("repos/prebid/repo/releases/123", write.call_args.args[0])
        payload = json.loads(write.call_args.kwargs["input"])
        self.assertEqual(list(payload), ["body"])
        self.assertIn("news", payload["body"])
        self.assertIn("measurements", payload["body"])
