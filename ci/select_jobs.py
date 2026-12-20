"""Select PR checks from the actual merge tree, and verify their final results."""
import json
import os
from pathlib import Path
import subprocess
import sys


def select(base, merge):
    diff = subprocess.check_output([
        'git', 'diff', '--no-renames', '--name-only', '-z', base, merge, '--'
    ], stderr=subprocess.PIPE)
    files = [os.fsdecode(name) for name in diff.split(b'\0') if name]

    def changed(*prefixes):
        return any(path.startswith(prefixes) for path in files)

    shared = changed('backend/contracts/', 'ci/', '.github/workflows/') or 'Makefile' in files
    java = shared or changed('backend/chat/')
    selected = {
        'java': java,
        'contracts': java or changed('frontend/web/src/app/api/') or 'frontend/web/openapitools.json' in files,
        'web': shared or changed('frontend/web/'),
        'helm': shared or changed('deploy/'),
    }
    for job, entry in [('delivery', Path('backend/delivery/go.mod')), ('gateway', Path('backend/gateway/gradlew'))]:
        relevant = shared or changed(str(entry.parent) + '/')
        present = entry.is_file()
        if relevant and entry.parent.exists() and not present:
            raise ValueError(f'Missing {entry}')
        selected[job] = relevant and present
    return selected


def verify(needs):
    plan = needs['plan']
    if plan['result'] != 'success':
        raise ValueError('Job selection failed')
    selected = json.loads(plan['outputs']['selected'])
    if set(selected) != set(needs) - {'plan'}:
        raise ValueError('Selection does not match workflow jobs')
    errors = []
    for job, enabled in selected.items():
        expected = 'success' if enabled else 'skipped'
        result = needs[job]['result']
        print(f'- {job}: {result} (expected {expected})')
        if result != expected:
            errors.append(job)
    if errors:
        raise ValueError(f'Unexpected results for {errors}')


if __name__ == '__main__':
    if sys.argv[1:] == ['verify']:
        verify(json.loads(os.environ['NEEDS']))
    else:
        print('selected=' + json.dumps(select(*sys.argv[1:]), separators=(',', ':')))
