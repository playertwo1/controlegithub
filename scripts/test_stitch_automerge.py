"""Run the merge gate of stitch-automerge.yml against a fake gh; nothing reaches GitHub."""
import json
import os
from pathlib import Path
import subprocess
import tempfile
import textwrap
import unittest

WORKFLOW = Path(__file__).resolve().parents[1] / '.github/workflows/stitch-automerge.yml'
SHA = 'a' * 40
FAKE_GH = r'''#!/usr/bin/env bash
if [ "$1 $2" = "pr merge" ]; then
  echo "$*" >> "$FAKE/merges"
  [ ! -e "$FAKE/head_moved" ] && exit 0
  echo "Head branch was modified. Review and try the merge again." >&2
  exit 1
fi
case "$*" in
  *check-runs*) cat "$FAKE"/checks-1.json; case "$*" in *--paginate*) cat "$FAKE"/checks-2.json 2>/dev/null || true;; esac;;
  */status) cat "$FAKE/status.json";;
  *) echo "unexpected gh call: $*" >&2; exit 2;;
esac
'''


def gate_script():
    """Extract the bash block and its REQUIRED_CHECKS value without a YAML dependency."""
    text = WORKFLOW.read_text(encoding='utf-8')
    required = text.split("REQUIRED_CHECKS: '", 1)[1].split("'", 1)[0]
    return required, textwrap.dedent(text.split('        run: |\n', 1)[1])


def check(name, conclusion='success', app='github-actions'):
    status = 'completed' if conclusion else 'in_progress'
    return {'name': name, 'status': status, 'conclusion': conclusion, 'app': {'slug': app}}


GREEN = [check('build'), check('instrumented')]


class StitchAutomergeTest(unittest.TestCase):
    def run_gate(self, *pages, status=None, head_moved=False, raw_second_page=None):
        required, script = gate_script()
        with tempfile.TemporaryDirectory() as folder:
            fake = Path(folder)
            for number, runs in enumerate(pages, 1):
                (fake / f'checks-{number}.json').write_text(json.dumps({'check_runs': runs}))
            (fake / 'status.json').write_text(json.dumps(status or {'total_count': 0, 'state': 'pending'}))
            if raw_second_page:
                (fake / 'checks-2.json').write_text(raw_second_page)
            if head_moved:
                (fake / 'head_moved').touch()
            for name, body in {'gh': FAKE_GH, 'sleep': '#!/bin/sh\n'}.items():
                (fake / name).write_text(body)
                (fake / name).chmod(0o755)
            env = {**os.environ, 'PATH': f"{fake}:{os.environ['PATH']}", 'FAKE': folder, 'PR_NUMBER': '7',
                   'HEAD_SHA': SHA, 'REPO': 'o/r', 'REQUIRED_CHECKS': required}
            # Two polls are enough to tell "keeps waiting" from "merges".
            script = script.replace('MAX_ATTEMPTS=120', 'MAX_ATTEMPTS=2')
            result = subprocess.run(['bash', '-c', script], env=env, capture_output=True, text=True, timeout=30)
            merges = fake / 'merges'
            return result, merges.read_text().splitlines() if merges.exists() else []

    def assert_blocked(self, *pages, **options):
        result, merges = self.run_gate(*pages, **options)
        self.assertNotEqual(0, result.returncode, result.stdout)
        self.assertEqual([], merges)

    def test_green_merges_once_bound_to_the_validated_commit(self):
        result, merges = self.run_gate(GREEN)
        self.assertEqual(0, result.returncode, result.stdout + result.stderr)
        self.assertEqual([f'pr merge 7 --repo o/r --squash --delete-branch --match-head-commit {SHA}'], merges)

    def test_push_during_merge_fails_without_a_second_attempt(self):
        result, merges = self.run_gate(GREEN, head_moved=True)
        self.assertNotEqual(0, result.returncode)
        self.assertEqual(1, len(merges))

    def test_required_check_missing_pending_or_not_successful(self):
        self.assert_blocked([check('build')])
        self.assert_blocked([check('instrumented')])
        self.assert_blocked([])
        self.assert_blocked([check('build'), check('instrumented', None)])
        for conclusion in ('failure', 'cancelled', 'timed_out', 'skipped', 'neutral'):
            with self.subTest(conclusion):
                self.assert_blocked([check('build'), check('instrumented', conclusion)])

    def test_required_check_from_another_app_does_not_count(self):
        self.assert_blocked([check('build'), check('instrumented', app='other-app')])

    def test_duplicated_or_extra_check_still_running_blocks(self):
        self.assert_blocked(GREEN + [check('build', None)])
        self.assert_blocked(GREEN + [check('extra', None)])

    def test_failing_check_read_aborts_without_merging(self):
        # A truncated page makes jq fail; the gate must stop instead of trusting what it has.
        result, merges = self.run_gate(GREEN, raw_second_page='{"check_runs": [')
        self.assertNotEqual(0, result.returncode)
        self.assertEqual([], merges)

    def test_failure_on_second_page_blocks(self):
        self.assert_blocked(GREEN, [check('extra', 'failure')])

    def test_required_check_on_second_page_counts(self):
        result, merges = self.run_gate([check('build')], [check('instrumented')])
        self.assertEqual(0, result.returncode, result.stdout + result.stderr)
        self.assertEqual(1, len(merges))

    def test_legacy_status_failure_blocks(self):
        self.assert_blocked(GREEN, status={'total_count': 1, 'state': 'failure'})
        self.assert_blocked(GREEN, status={'total_count': 1, 'state': 'pending'})


if __name__ == '__main__':
    unittest.main()
