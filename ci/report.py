"""Publish only structured results, never captured output or exception bodies."""
import json
import os
from pathlib import Path
import re
import xml.etree.ElementTree as ET


def junit(source, destination):
    clean = ET.Element('testsuites')
    for path in sorted(source.glob('TEST-*.xml')):
        suite = ET.parse(path).getroot()
        output = ET.SubElement(clean, 'testsuite', {
            key: suite.get(key, '') for key in ('name', 'tests', 'failures', 'errors', 'skipped', 'time')
        })
        for index, case in enumerate(suite.findall('testcase'), 1):
            test = ET.SubElement(output, 'testcase', {
                key: case.get(key, '') for key in ('classname', 'name', 'time')
            })
            # Parameterized display names can contain actual arguments.
            if not re.fullmatch(r'\w+(?:\(\))?', test.get('name')):
                test.set('name', f'case-{index}')
            for status in ('skipped', 'failure', 'error'):
                child = case.find(status)
                if child is None:
                    continue
                result = ET.SubElement(test, status)
                if case.get('classname') == 'com.ssau.chat.ArchitectureTest':
                    classes = re.findall(r'com\.ssau\.chat(?:\.\w+)*\.[A-Z]\w*', child.get('message', ''))
                    result.set('message', case.get('name') + ': ' + ', '.join(sorted(set(classes))))
    if len(clean):
        ET.ElementTree(clean).write(destination, encoding='utf-8', xml_declaration=True)


def karma(log):
    totals = re.findall(r'TOTAL: (?:([0-9]+) FAILED, )?([0-9]+) SUCCESS', log)
    if not totals:
        return 'no totals'
    failed, passed = totals[-1]
    return {'failed': int(failed or 0), 'passed': int(passed)}


def main():
    job = os.environ['GITHUB_JOB']
    temp = Path(os.environ['RUNNER_TEMP'])
    out = temp / 'ci-report'
    out.mkdir()
    report = {key: os.environ[key] for key in ('GITHUB_JOB', 'GITHUB_SHA', 'BASE_SHA', 'HEAD_SHA')}
    steps = json.loads(os.environ['STEPS'])
    report['steps'] = {key: step['outcome'] for key, step in steps.items() if not key.startswith('__')}
    if job in ('java', 'contracts', 'gateway'):
        module = 'backend/gateway' if job == 'gateway' else 'backend/chat'
        task = 'exportOpenApi' if job == 'contracts' else 'test'
        junit(Path(module, 'build/test-results', task), out / 'junit.xml')
    if job == 'web' and (temp / 'karma.log').exists():
        report['karma'] = karma((temp / 'karma.log').read_text(errors='replace'))
    if job == 'contracts' and report['steps'].get('compare') == 'success':
        changes = json.loads((temp / 'changes.json').read_text())
        report['compatibility'] = changes
        for scope, findings in changes.items():
            if findings:
                print(f'::warning::{scope} requires compatibility review ({len(findings)})')
    content = json.dumps(report, indent=2, ensure_ascii=False)
    (out / 'result.json').write_text(content + '\n')
    with open(os.environ['GITHUB_STEP_SUMMARY'], 'a') as summary:
        summary.write('    ' + content.replace('\n', '\n    ') + '\n')


if __name__ == '__main__':
    main()
