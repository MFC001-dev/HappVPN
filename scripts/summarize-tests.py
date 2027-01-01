#!/usr/bin/env python3
from pathlib import Path
import json,xml.etree.ElementTree as ET
root=Path(__file__).resolve().parent.parent
files=list((root/'app/build/test-results/testReleaseUnitTest').glob('TEST-*.xml'))
summary={'suites':len(files),'tests':0,'failures':0,'errors':0,'skipped':0}
for p in files:
    tree=ET.parse(p).getroot()
    for k in ('tests','failures','errors','skipped'): summary[k]+=int(tree.get(k,'0'))
assert summary['tests']==115 and summary['failures']==summary['errors']==0,summary
(root/'verification/unit-tests.json').write_text(json.dumps(summary,indent=2)+'\n')
print(json.dumps(summary,indent=2))
