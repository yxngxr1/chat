import json
import os
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest.mock import patch

from select_jobs import select, verify


def git(*args):
    return subprocess.check_output(['git', *args], text=True).strip()


class Selection(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.addCleanup(os.chdir, Path.cwd())
        os.chdir(tmp.name)
        git('init', '-q', '-b', 'main')
        git('config', 'user.name', 'Fixture')
        git('config', 'user.email', 'fixture@localhost')
        self.base = self.commit('backend/chat/file', 'one\ntwo\nthree\n')

    def commit(self, name, content='fixture'):
        file = Path(name)
        file.parent.mkdir(parents=True, exist_ok=True)
        file.write_text(content)
        git('add', '.')
        git('commit', '-qm', 'fixture')
        return git('rev-parse', 'HEAD')

    def check(self, *expected):
        result = select(self.base, 'HEAD')
        self.assertEqual({job for job, run in result.items() if run}, set(expected))
        self.base = git('rev-parse', 'HEAD')

    def test_components(self):
        self.commit('docs/example')
        self.check()
        self.commit('backend/chat/src/file')
        self.check('java', 'contracts')
        self.commit('frontend/web/src/main.ts')
        self.check('web')
        self.commit('deploy/chart/Chart.yaml')
        self.check('helm')
        self.commit('ci/test')
        self.check('java', 'web', 'contracts', 'helm')
        self.commit('frontend/web/src/app/api/with\nnewline')
        self.check('web', 'contracts')
        self.commit('backend/delivery/go.mod')
        self.check('delivery')
        self.commit('backend/delivery/test.go')
        self.check('delivery')
        self.commit('backend/gateway/gradlew')
        self.check('gateway')
        self.commit('backend/gateway/src/Main.kt')
        self.check('gateway')
        self.commit('backend/contracts/asyncapi.yaml')
        self.check('java', 'contracts', 'delivery', 'gateway', 'web', 'helm')
        git('mv', 'backend/chat/file', 'backend/gateway/file')
        self.commit('docs/move')
        self.check('java', 'contracts', 'gateway')
        self.commit('backend/delivery/new.go')
        Path('backend/delivery/go.mod').unlink()
        self.commit('docs/missing')
        with self.assertRaises(ValueError):
            select(self.base, 'HEAD')

    def test_missing_gateway_wrapper(self):
        self.commit('backend/gateway/build.gradle.kts')
        with self.assertRaisesRegex(ValueError, 'Missing backend/gateway/gradlew'):
            select(self.base, 'HEAD')

    def test_missing_revision(self):
        with self.assertRaises(subprocess.CalledProcessError):
            select(self.base, 'missing')

    def test_move_in_base(self):
        git('switch', '-qc', 'pr')
        self.commit('backend/chat/file', 'one\ntwo\nthree\nfour\n')
        git('switch', '-q', 'main')
        self.commit('backend/gateway/gradlew')
        git('mv', 'backend/chat/file', 'backend/gateway/file')
        self.base = self.commit('docs/move')
        git('merge', '--no-ff', '-qm', 'merge', 'pr')
        self.check('gateway')

    @patch('builtins.print')
    def test_gate(self, _print):
        needs = {'plan': {'result': 'success', 'outputs': {'selected': json.dumps({'web': True})}},
                 'web': {'result': 'success'}}
        verify(needs)
        for status in ('skipped', 'failure', 'cancelled'):
            needs['web']['result'] = status
            with self.assertRaises(ValueError):
                verify(needs)
        needs['plan']['outputs']['selected'] = '{"web":false}'
        needs['web']['result'] = 'skipped'
        verify(needs)
