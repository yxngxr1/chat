import os
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

from report import junit, karma, main


class Report(unittest.TestCase):
    def test_gateway_report(self):
        with tempfile.TemporaryDirectory() as tmp:
            current = Path.cwd()
            try:
                os.chdir(tmp)
                source = Path('backend/gateway/build/test-results/test')
                source.mkdir(parents=True)
                (source / 'TEST-gateway.xml').write_text('<testsuite name="GatewayTests"/>')
                with patch.dict(os.environ, GITHUB_JOB='gateway', RUNNER_TEMP=tmp, STEPS='{}',
                                GITHUB_SHA='merge', BASE_SHA='base', HEAD_SHA='head',
                                GITHUB_STEP_SUMMARY='summary'):
                    main()
                self.assertIn('GatewayTests', Path('ci-report/junit.xml').read_text())
            finally:
                os.chdir(current)

    def test_only_structured_results(self):
        with tempfile.TemporaryDirectory() as tmp:
            directory = Path(tmp)
            (directory / 'TEST-arch.xml').write_text("""
              <testsuite name="ArchitectureTest" hostname="SECRET">
                <testcase classname="com.ssau.chat.ArchitectureTest" name="entities">
                  <failure message="com.ssau.chat.entity.Probe.field com.ssau.chat.security.service.JwtService SECRET">SECRET</failure>
                  <system-out>SECRET</system-out>
                </testcase>
                <testcase name="[1] token=SECRET" classname="Example"/>
              </testsuite>""")
            target = directory / 'junit.xml'
            junit(directory, target)
            text = target.read_text()
            self.assertNotIn('SECRET', text)
            for name in ('entities', 'Probe', 'JwtService'):
                self.assertIn(name, text)
        self.assertEqual(karma('SECRET\nTOTAL: 12 FAILED, 16 SUCCESS'), {'failed': 12, 'passed': 16})
        self.assertEqual(karma('TOTAL: 28 SUCCESS'), {'failed': 0, 'passed': 28})
