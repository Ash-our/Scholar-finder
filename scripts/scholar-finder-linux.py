#!/usr/bin/env python3
"""Start Scholar Finder from the latest published Pages release."""

import argparse
import hashlib
from http.client import HTTPException
import io
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import time
from urllib.request import Request, urlopen
import webbrowser
import zipfile


BASE = "https://scholar-finder.pages.dev/downloads/"
APP = "http://127.0.0.1:8080/"
HOME = Path(os.environ.get("XDG_DATA_HOME") or Path.home() / ".local/share") / "scholar-finder"
PROJECT = "scholar-finder-linux"


def download(name, limit, timeout):
    request = Request(BASE + name, headers={
        "User-Agent": "ScholarFinder-Linux/1.0 (+https://scholar-finder.pages.dev/)",
        "Accept": "application/json" if name.endswith(".json") else "application/zip",
    })
    with urlopen(request, timeout=timeout) as response:
        data = response.read(limit + 1)
    if len(data) > limit:
        raise ValueError("Download exceeded its size limit.")
    return data


def release():
    digest = json.loads(download("linux-launcher.json", 4096, 6))["sha256"]
    if not isinstance(digest, str) or not re.fullmatch("[a-f0-9]{64}", digest):
        raise ValueError("Invalid release manifest.")
    target = HOME / digest
    if not (target / "docker-compose.yml").is_file():
        print("Downloading Scholar Finder…")
        data = download("scholar-finder.zip", 25 * 1024 * 1024, 90)
        if hashlib.sha256(data).hexdigest() != digest:
            raise ValueError("The project ZIP failed its checksum check.")
        with tempfile.TemporaryDirectory(dir=HOME) as stage, zipfile.ZipFile(io.BytesIO(data)) as archive:
            if "scholar-finder/docker-compose.yml" not in archive.namelist():
                raise ValueError("Missing Docker Compose file.")
            archive.extractall(stage)
            (Path(stage) / "scholar-finder").rename(target)
    return target


def installed():
    marker = HOME / "current"
    if marker.is_file():
        digest = marker.read_text().strip()
        if re.fullmatch("[a-f0-9]{64}", digest) and (HOME / digest / "docker-compose.yml").is_file():
            return HOME / digest
    return None


def wait_for_app():
    deadline = time.monotonic() + 120
    while time.monotonic() < deadline:
        try:
            with urlopen(APP + "api/health", timeout=2) as response:
                health = json.load(response)
            if (isinstance(health, dict) and health.get("application") == "scholarship-map"
                    and health.get("status") == "ok"):
                return
        except (OSError, ValueError, HTTPException):
            pass
        time.sleep(1)
    raise RuntimeError("The local app did not become ready.")


def launch(stop, log):
    def docker(*args, cwd=HOME):
        return subprocess.run(["docker", *args], cwd=cwd, check=True, stdout=log, stderr=log)

    try:
        docker("compose", "version")
        host = os.getenv("DOCKER_HOST")
        if not host or os.getenv("DOCKER_CONTEXT"):
            host = subprocess.check_output(
                ["docker", "context", "inspect", "--format", "{{.Endpoints.docker.Host}}"],
                text=True, stderr=log,
            ).strip()
        if not host.startswith("unix://"):
            raise RuntimeError("Select a local Docker context to run Scholar Finder.")
        docker("info", "--format", "{{.ServerVersion}}")
    except (FileNotFoundError, subprocess.CalledProcessError) as error:
        raise RuntimeError("Install Docker with Compose v2 and start Docker for this user.") from error

    previous = installed()
    target = previous
    if not stop:
        print("Checking for updates…")
        try:
            target = release()
        except (OSError, ValueError, KeyError, TypeError, HTTPException, zipfile.BadZipFile) as error:
            print(error, file=log)
            if previous is None:
                raise RuntimeError("Download failed. Check your connection and try again.") from error
            print("Update unavailable. Using the installed version.")
    if target is None:
        print("No local installation found.")
        return

    def compose(*args):
        docker("compose", "-p", PROJECT, "-f", "docker-compose.yml", *args, cwd=target)

    if not stop:
        update = previous != target
        print("Preparing the app. This may take several minutes…" if update else "Starting Scholar Finder…")
        try:
            flags = ["--build"] if update else []
            compose("up", "-d", *flags)
            wait_for_app()
            (HOME / "current.tmp").write_text(target.name)
            (HOME / "current.tmp").replace(HOME / "current")
            print("Ready:", APP)
            webbrowser.open(APP)
            if not sys.stdin.isatty():
                print("To stop, run: python3 scholar-finder-linux.py --stop")
                return
            input("Press Enter to stop Scholar Finder and keep your data. ")
        except (KeyboardInterrupt, EOFError):
            print()
        except (subprocess.CalledProcessError, RuntimeError, OSError):
            try:
                compose("logs", "--tail", "30")
            finally:
                if previous is None:
                    compose("stop")
            raise
    print("Stopping Scholar Finder…")
    compose("stop")
    print("Stopped. Local data retained.")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--stop", action="store_true", help="Stop the local app and retain its data.")
    args = parser.parse_args()
    HOME.mkdir(parents=True, exist_ok=True, mode=0o700)
    path = HOME / ("stop.log" if args.stop else "launcher.log")
    with path.open("w") as log:
        try:
            launch(args.stop, log)
        except KeyboardInterrupt:
            sys.exit("Cancelled.")
        except (OSError, RuntimeError, subprocess.CalledProcessError) as error:
            print(error, file=log)
            reason = "Docker Compose failed." if isinstance(error, subprocess.CalledProcessError) else str(error)
            sys.exit(f"{reason}\nDetails: {path}")


if __name__ == "__main__":
    main()
