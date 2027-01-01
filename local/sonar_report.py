# Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
"""Prints what SonarQube found in a project. Ends with an error if that is anything."""
import json
import sys
from pathlib import Path

project, folder = sys.argv[1], Path(sys.argv[2])
issues = json.loads((folder / "issues.json").read_text())["issues"]
hotspots = json.loads((folder / "hotspots.json").read_text())["hotspots"]
measures = json.loads((folder / "measures.json").read_text())["component"]["measures"]
print(f"{project}: {len(issues)} issues, {len(hotspots)} hotspots, {measures[0]['value'] if measures else 'no'}% coverage")
for found in issues + hotspots:
    print(f"  {found['component'].split(':')[-1]}:{found.get('line', '')} {found['message']} ({found.get('rule') or found.get('ruleKey')})")
# A scan without coverage has missed the test results.
sys.exit(bool(issues or hotspots or not measures))
