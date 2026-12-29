"""Checks that a built app is the one we mean to install, and that it can't talk to the emulators.

Usage: check_apk.py <apk> <google-services.json> <gradle.properties> <aapt2>
"""

import json
import re
import subprocess
import sys
import zipfile
from pathlib import Path


def expected(properties):
    return dict(line.split("=", 1) for line in properties.splitlines() if line.startswith("logre."))


def problems(badging, manifest, contents, project, wanted):
    found = []

    def need(ok, problem):
        if not ok:
            found.append(problem)

    name = re.search(r"^package: name='([^']*)' versionCode='(\d*)' versionName='([^']*)'", badging, re.M)
    version = wanted["logre.version"]
    need(name and name[1] == wanted["logre.applicationId"], "It has another application ID than gradle.properties")
    need(name and name[2] == name[3] == version, "It has another version than gradle.properties")
    need("application-debuggable" not in badging and "debuggable" not in manifest, "It is a debug build")
    need("testOnly" not in manifest, "It is only for tests")
    need(re.search(r"usesCleartextTraffic\(\w+\)=false", manifest), "It may send data without encryption")
    need("networkSecurityConfig" not in manifest, "It has its own rules for the network, as only debug builds have")
    need(re.search(r"allowBackup\(\w+\)=false", manifest), "It lets Android copy its data")
    has = lambda text: any(text.encode(code) in data for data in contents for code in ("utf-8", "utf-16-le"))
    need(not has("demo-logre"), "It knows the project of the emulators")
    need(has(project), "It doesn't know the Firebase project")
    return found


def main(apk, services, properties, aapt2):
    dump = lambda *what: subprocess.run([aapt2, "dump", *what, apk], check=True, capture_output=True, text=True).stdout
    with zipfile.ZipFile(apk) as file:
        contents = [file.read(name) for name in file.namelist()]
    project = json.loads(Path(services).read_text())["project_info"]["project_id"]
    found = problems(
        dump("badging"),
        dump("xmltree", "--file", "AndroidManifest.xml"),
        contents,
        project,
        expected(Path(properties).read_text()),
    )
    for problem in found:
        print(f"STOPPED: {problem}.", file=sys.stderr)
    if not found:
        print(f"OK: {apk} is a real release for {project}, and can't reach the emulators.")
    return bool(found)


if __name__ == "__main__":
    sys.exit(main(*sys.argv[1:]))
