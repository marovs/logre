"""Fails unless the shards together ran every Android test exactly once."""

import re
import sys
from collections import Counter
from pathlib import Path
from xml.etree import ElementTree


def listed(text):
    """The tests in the raw output of `am instrument -r -e log true`."""
    if not re.search(r"^INSTRUMENTATION_CODE: -1\s*$", text, re.M):
        raise ValueError("the test runner didn't finish its list")
    tests, promised, fields = [], set(), {}
    for line in text.splitlines():
        if field := re.match(r"INSTRUMENTATION_STATUS: (\w+)=(.*)", line):
            fields[field[1]] = field[2]
        elif code := re.match(r"INSTRUMENTATION_STATUS_CODE: (-?\d+)", line):
            if code[1] == "1":
                tests.append((fields["class"], fields["test"]))
                promised.add(int(fields["numtests"]))
            elif code[1] not in ("0", "-3"):
                raise ValueError(f"the test runner couldn't list {fields.get('class')}")
            fields = {}
    if promised != {len(tests)}:
        raise ValueError(f"the test runner promised {sorted(promised)} tests and listed {len(tests)}")
    return Counter(tests)


def problems(folder):
    found = []
    shards, lists, ran = [], [], Counter()
    for marker in sorted(Path(folder).rglob("shard.txt")):
        shard = marker.read_text().strip()
        shards.append(shard)
        tests, skipped = Counter(), 0
        for file in marker.parent.glob("TEST-*.xml"):
            for case in ElementTree.parse(file).iter("testcase"):
                tests[case.get("classname"), case.get("name")] += 1
                skipped += case.find("skipped") is not None
        print(f"Shard {shard} ran {tests.total()} tests, {skipped} of them skipped")
        if not tests:
            found.append(f"Shard {shard} ran no tests")
        ran += tests
        try:
            lists.append(listed((marker.parent / "all-tests.txt").read_text()))
        except (OSError, ValueError, KeyError) as error:
            found.append(f"No full list from shard {shard}: {error}")

    parts = {shard.partition("/")[2] for shard in shards}
    count = int(parts.pop()) if len(parts) == 1 else 0
    if not count or sorted(shards) != sorted(f"{part}/{count}" for part in range(1, count + 1)):
        found.append(f"Expected the results of every shard once, and got: {', '.join(shards) or 'none'}")
    if not lists:
        return [*found, "There is no full list of tests to compare with"]
    if any(other != lists[0] for other in lists):
        found.append("The shards don't have the same full list of tests")

    every = lists[0]
    print(f"The full list has {every.total()} tests")
    for name, times in every.items():
        if times > 1:
            found.append(f"Two tests have the same name, so they can't be told apart: {'.'.join(name)}")
    for name in sorted(every.keys() | ran.keys()):
        if name not in every:
            found.append(f"Not in the full list: {'.'.join(name)}")
        elif not ran[name]:
            found.append(f"Never ran: {'.'.join(name)}")
        elif ran[name] > 1:
            found.append(f"Ran {ran[name]} times: {'.'.join(name)}")
    return found


if __name__ == "__main__":
    found = problems(sys.argv[1])
    for problem in found:
        print(f"::error::{problem}")
    if found:
        sys.exit(1)
    print("Every test ran exactly once")
