"""Update only the measurement section, preserving hand-written release notes."""

import json
import os
import subprocess

START = "<!-- prebid-android-metrics:start -->"
END = "<!-- prebid-android-metrics:end -->"


def merge_notes(notes, report, method):
    if not report.strip():
        raise ValueError("Missing measurements")
    section = f"{START}\n{report.strip()}\n\n[Measurement method]({method})\n{END}"
    if START not in notes and END not in notes:
        return notes + ("\n\n" if notes else "") + section
    if notes.count(START) != 1 or notes.count(END) != 1 or notes.index(START) > notes.index(END):
        raise ValueError("Ambiguous measurement markers in release notes")
    return notes.split(START)[0] + section + notes.split(END)[1]


def main():
    repository = os.environ["GITHUB_REPOSITORY"]
    endpoint = f"repos/{repository}/releases/{os.environ['RELEASE_ID']}"
    release = json.loads(subprocess.check_output(["gh", "api", endpoint]))
    if release["tag_name"] != os.environ["GITHUB_REF_NAME"]:
        raise ValueError("Release tag changed during measurement")
    method = f"https://github.com/{repository}/blob/{os.environ['GITHUB_SHA']}/scripts/release-metrics/README.md"
    body = merge_notes(release["body"] or "", os.environ["REPORT"], method)
    if body == release["body"]:
        return
    subprocess.run(["gh", "api", "--silent", "-X", "PATCH", endpoint, "--input", "-"],
                   input=json.dumps({"body": body}), text=True, check=True)


if __name__ == "__main__":
    main()
