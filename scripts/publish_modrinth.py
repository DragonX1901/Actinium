#!/usr/bin/env python3
import hashlib
import json
import os
import re
import sys
import urllib.error
import urllib.request
import uuid
from pathlib import Path

API = "https://api.modrinth.com/v2"
PROJECT = "SQRD3TA2"
ROOT = Path(__file__).resolve().parent.parent


def request(path, body=None, headers=None):
    call = urllib.request.Request(API + path, body, {"User-Agent": "mod-release-workflow", **(headers or {})})
    try:
        with urllib.request.urlopen(call, timeout=120) as response:
            return json.load(response)
    except urllib.error.HTTPError as error:
        sys.exit(f"Modrinth answered {error.code}: {error.read().decode(errors='replace')[:500]}")


def notes(version):
    text = (ROOT / "CHANGELOG.md").read_text()
    section = re.search(rf"^## {re.escape(version)}\n(.*?)(?=^## |\Z)", text, re.M | re.S)
    if not section or not section.group(1).strip():
        sys.exit(f"CHANGELOG.md has no section for {version}")
    return section.group(1).strip() + "\n"


def channel(version):
    for name in ("alpha", "beta"):
        if name in version:
            return name
    return "beta" if "-" in version else "release"


def payload(version):
    properties = (ROOT / "gradle.properties").read_text()
    minecraft = re.search(r"^minecraft_version=(.+)$", properties, re.M).group(1).strip()
    return {
        "project_id": PROJECT,
        "name": f"Actinium {version}",
        "version_number": version,
        "changelog": notes(version),
        "dependencies": [],
        "game_versions": [minecraft],
        "version_type": channel(version),
        "loaders": ["neoforge"],
        "featured": False,
        "file_parts": ["jar"],
        "primary_file": "jar",
    }


def upload(data, jar, token):
    boundary = uuid.uuid4().hex
    head = (
        f'--{boundary}\r\nContent-Disposition: form-data; name="data"\r\n'
        f"Content-Type: application/json\r\n\r\n{json.dumps(data)}\r\n"
        f'--{boundary}\r\nContent-Disposition: form-data; name="jar"; filename="{jar.name}"\r\n'
        "Content-Type: application/java-archive\r\n\r\n"
    )
    body = head.encode() + jar.read_bytes() + f"\r\n--{boundary}--\r\n".encode()
    return request("/version", body, {
        "Authorization": token,
        "Content-Type": f"multipart/form-data; boundary={boundary}",
    })


def main():
    command, version = sys.argv[1:3]
    if command == "notes":
        print(notes(version), end="")
        return

    jar = Path(sys.argv[3])
    data = payload(version)
    digest = hashlib.sha1(jar.read_bytes()).hexdigest()
    print(f"{jar.name}: {jar.stat().st_size} bytes, sha1 {digest}, {data['version_type']} for {data['game_versions'][0]}")
    if any(entry["version_number"] == version for entry in request(f"/project/{PROJECT}/version")):
        print(f"{version} is already on Modrinth, nothing to upload")
        return
    if command != "publish":
        print(f"{version} is not on Modrinth yet and would be uploaded")
        return

    token = os.environ.get("MODRINTH_TOKEN", "").strip()
    if not token:
        sys.exit("The MODRINTH_TOKEN repository secret is not set")
    result = upload(data, jar, token)
    if result["files"][0]["hashes"]["sha1"] != digest:
        sys.exit("The uploaded file does not match the built jar")
    print(f"Published https://modrinth.com/mod/{PROJECT}/version/{result['id']}")


if __name__ == "__main__":
    main()
