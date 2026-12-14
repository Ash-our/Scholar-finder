import hashlib
import importlib.util
import io
import json
import os
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
import zipfile


script = Path(__file__).resolve().parents[1] / "scripts/scholar-finder-linux.py"
spec = importlib.util.spec_from_file_location("launcher", script)
launcher = importlib.util.module_from_spec(spec)
spec.loader.exec_module(launcher)


def package(version):
    data = io.BytesIO()
    with zipfile.ZipFile(data, "w") as archive:
        archive.writestr(zipfile.ZipInfo("scholar-finder/docker-compose.yml"), version)
    digest = hashlib.sha256(data.getvalue()).hexdigest()
    return [io.BytesIO(json.dumps({"sha256": digest}).encode()), io.BytesIO(data.getvalue())]


def healthy():
    return io.BytesIO(b'{"status":"ok","application":"scholarship-map"}')


class LauncherTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.addCleanup(patch.stopall)
        patch.object(launcher, "HOME", Path(tmp.name)).start()
        patch.dict(os.environ, DOCKER_HOST="unix:///var/run/docker.sock", DOCKER_CONTEXT="").start()
        patch("sys.stdout", io.StringIO()).start()
        patch("builtins.input", return_value="").start()
        patch("sys.stdin.isatty", return_value=True).start()
        patch("time.sleep").start()
        self.open = patch("webbrowser.open").start()
        self.docker = patch("subprocess.run").start()
        self.url = patch.object(launcher, "urlopen").start()
        self.log = io.StringIO()

    def commands(self):
        return [args[0][0][6:] for args in self.docker.call_args_list if "-p" in args[0][0]]

    def test_install_reuse_upgrade_and_enter_to_stop(self):
        self.url.side_effect = package("v1") + [OSError(), healthy()] + [
            package("v1")[0], healthy()
        ] + package("v2") + [healthy()]
        launcher.launch(False, self.log)
        first = launcher.installed()
        self.assertEqual((first / "docker-compose.yml").read_text(), "v1")
        launcher.launch(False, self.log)
        self.assertEqual(launcher.installed(), first)
        launcher.launch(False, self.log)
        self.assertEqual((launcher.installed() / "docker-compose.yml").read_text(), "v2")
        self.assertEqual(self.open.call_count, 3)
        self.assertEqual(self.commands(), [
            ["up", "-d", "--build"], ["stop"], ["up", "-d"], ["stop"],
            ["up", "-d", "--build"], ["stop"],
        ])
        for args, kwargs in self.docker.call_args_list:
            if "-p" in args[0]:
                self.assertEqual(args[0][2:6], ["-p", "scholar-finder-linux", "-f", "docker-compose.yml"])
                self.assertEqual(kwargs["stdout"], self.log)
                self.assertEqual(kwargs["stderr"], self.log)

    def test_identifies_launcher_for_both_pages_downloads(self):
        self.url.side_effect = package("v1")
        launcher.release()
        manifest, archive = [args[0] for args, _ in self.url.call_args_list]
        for request in (manifest, archive):
            self.assertTrue(request.get_header("User-agent").startswith("ScholarFinder-Linux/"))
        self.assertEqual(manifest.get_header("Accept"), "application/json")
        self.assertEqual(archive.get_header("Accept"), "application/zip")

    def test_invalid_download_never_runs_on_first_install(self):
        self.url.side_effect = [package("v1")[0], package("v2")[1]]
        with self.assertRaisesRegex(RuntimeError, "Download failed"):
            launcher.launch(False, self.log)
        self.assertIn("checksum", self.log.getvalue())
        self.assertIsNone(launcher.installed())
        self.assertEqual(self.commands(), [])

    def test_cached_fallback_and_offline_stop(self):
        self.url.side_effect = package("v1") + [healthy(), OSError(), healthy()]
        launcher.launch(False, self.log)
        self.docker.reset_mock()
        launcher.launch(False, self.log)
        self.assertEqual(self.commands(), [["up", "-d"], ["stop"]])
        self.url.reset_mock()
        self.docker.reset_mock()
        launcher.launch(True, self.log)
        self.url.assert_not_called()
        self.assertEqual(self.commands(), [["stop"]])

    def test_wrong_service_does_not_open_browser(self):
        self.url.side_effect = package("v1") + [io.BytesIO(b'{"status":"ok","application":"other"}')]
        with patch("time.monotonic", side_effect=[0, 1, 122]):
            with self.assertRaisesRegex(RuntimeError, "did not become ready"):
                launcher.launch(False, self.log)
        self.open.assert_not_called()
        self.assertIsNone(launcher.installed())
        self.assertEqual(self.commands()[-1], ["stop"])

    def test_remote_docker_context_refused(self):
        with patch.dict(os.environ, DOCKER_HOST="", DOCKER_CONTEXT="remote"), \
                patch("subprocess.check_output", return_value="ssh://remote"):
            with self.assertRaisesRegex(RuntimeError, "local Docker context"):
                launcher.launch(False, self.log)
        self.url.assert_not_called()
        self.assertEqual(self.commands(), [])
