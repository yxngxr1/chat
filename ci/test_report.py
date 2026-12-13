from pathlib import Path
import tempfile
import unittest

from report import junit, karma


class Report(unittest.TestCase):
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
