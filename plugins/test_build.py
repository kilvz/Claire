"""Packages produced by plugins/build.py must install into the app.

The app's installer (PluginInstaller.checkName) treats entries containing backslashes or colons as unsafe paths and rejects the whole package;
and on Windows os.path.relpath returns exactly those backslashes. Also, __pycache__/.pyc and Finder's
.DS_Store are not package content but get picked up by os.walk.

Run with: python3 -m unittest discover -s plugins -v
"""
import json
import os
import sys
import tempfile
import unittest
import zipfile

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import build  # noqa: E402


def make_plugin(root: str, name: str = "com.probe.demo", version: str = "1.0.0") -> str:
    """Build a minimal plugin with a script, a bytecode cache and a Finder record."""
    src = os.path.join(root, name)
    os.makedirs(os.path.join(src, "scripts"))
    os.makedirs(os.path.join(src, "__pycache__"))
    manifest = '{"schema":1,"id":"%s","name":"probe","version":"%s","kind":"capability"}\n' % (name, version)
    with open(os.path.join(src, "manifest.json"), "w", encoding="utf-8") as f:
        f.write(manifest)
    with open(os.path.join(src, "scripts", "run.sh"), "w", encoding="utf-8") as f:
        f.write("#!/bin/sh\necho hi\n")
    with open(os.path.join(src, "__pycache__", "run.cpython-312.pyc"), "wb") as f:
        f.write(b"\x00")
    with open(os.path.join(src, ".DS_Store"), "wb") as f:
        f.write(b"\x00")
    return src


class EntryNameTest(unittest.TestCase):
    def test_windows_relative_path_becomes_forward_slashes(self):
        self.assertEqual("scripts/rewrite_prompt.sh", build.entry_name("scripts\\rewrite_prompt.sh"))

    def test_posix_relative_path_is_left_alone(self):
        self.assertEqual("scripts/rewrite_prompt.sh", build.entry_name("scripts/rewrite_prompt.sh"))


class PackageTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = tmp.name
        make_plugin(self.root)
        module_root, module_dist = build.ROOT, build.DIST
        build.ROOT = self.root
        build.DIST = os.path.join(self.root, "dist")
        self.addCleanup(self._restore, module_root, module_dist)

    @staticmethod
    def _restore(module_root, module_dist):
        build.ROOT, build.DIST = module_root, module_dist

    def _names(self):
        zips = [f for f in os.listdir(build.DIST) if f.endswith(".zip")]
        self.assertEqual(1, len(zips), zips)
        with zipfile.ZipFile(os.path.join(build.DIST, zips[0])) as zf:
            return zf.namelist()

    def test_manifest_sits_at_the_zip_root(self):
        self.assertEqual(0, build.build())
        names = self._names()
        self.assertIn("manifest.json", names)
        self.assertIn("scripts/run.sh", names)

    def test_cache_and_finder_files_stay_out_of_the_package(self):
        self.assertEqual(0, build.build())
        names = self._names()
        left_overs = [n for n in names if "__pycache__" in n or n.endswith(".pyc") or n == ".DS_Store"]
        self.assertEqual([], left_overs)

    def test_windows_separators_never_reach_the_zip(self):
        # The installer rejects entries containing backslashes, and on Windows os.path.relpath returns backslashes.
        # Stub it here to return Windows-style values so the real packaging path runs end to end.
        real = build.os.path.relpath

        def windows_relpath(path, start):
            return real(path, start).replace("/", "\\")

        build.os.path.relpath = windows_relpath
        self.addCleanup(setattr, build.os.path, "relpath", real)
        self.assertEqual(0, build.build())
        names = self._names()
        self.assertEqual([], [n for n in names if "\\" in n])
        self.assertIn("scripts/run.sh", names)

    def test_every_entry_is_a_relative_slash_path(self):
        # checkName rejects absolute paths, backslashes, colons and `..` segments
        self.assertEqual(0, build.build())
        for name in self._names():
            self.assertNotIn("\\", name)
            self.assertNotIn(":", name)
            self.assertFalse(name.startswith("/"), name)
            self.assertNotIn("..", name.split("/"))


class BrokenManifestTest(unittest.TestCase):
    """A broken manifest must report which plugin and why.

    manifest.json is hand-written JSON, so mistakes are expected input: the App-side PluginManifest also rejects
    such manifests fail-closed. So here we need a plain-English message, not a json.decoder / KeyError stack — a stack would also let the plugins
    before it finish building while none after it build, and the packager can't tell which one is missing.
    """

    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = tmp.name
        module_root, module_dist = build.ROOT, build.DIST
        build.ROOT = self.root
        build.DIST = os.path.join(self.root, "dist")
        self.addCleanup(PackageTest._restore, module_root, module_dist)

    def _manifest(self, text: str, name: str = "com.probe.broken") -> str:
        src = os.path.join(self.root, name)
        os.makedirs(src, exist_ok=True)
        with open(os.path.join(src, "manifest.json"), "w", encoding="utf-8") as f:
            f.write(text)
        return name

    def _report(self, name: str = "com.probe.broken") -> str:
        with self.assertRaises(SystemExit) as caught:
            build.build()
        message = str(caught.exception.code)
        self.assertIn(name, message, message)
        self.assertNotIn("Traceback", message)
        return message

    def test_truncated_json_reports_the_plugin(self):
        self._manifest('{"schema":1,"id":"com.probe.broken",\n')
        self._report()

    def test_missing_version_reports_the_field(self):
        self._manifest('{"schema":1,"id":"com.probe.broken"}')
        self.assertIn("version", self._report())

    def test_missing_id_reports_the_field(self):
        self._manifest('{"schema":1,"version":"1.0.0"}')
        self.assertIn("id", self._report())

    def test_json_that_is_not_an_object_is_reported(self):
        self._manifest('[1,2,3]')
        self._report()

    def test_the_report_names_the_plugin_that_is_broken(self):
        # Good ones sort first, broken ones last: the error names the broken one, not the first directory hit.
        make_plugin(self.root, name="com.probe.a-good")
        self._manifest('{"schema":1,"version":"1.0.0"}', name="com.probe.z-broken")
        self.assertIn("com.probe.z-broken", self._report("com.probe.z-broken"))


class FilenameFieldTest(BrokenManifestTest):
    """id and version are spliced into the artifact filename, so their shape must be checked before packaging too.

    These two fields used to be checked only for presence, not for shape. When a hand-written manifest says "com.example/x",
    the resulting path has an extra nonexistent directory under dist, and the packager gets a FileNotFoundError traceback;
    the App side rejects the same manifest (invalid_id), so what's wanted here is a plain-English message too.
    Same for version: "../oops" would write the artifact outside dist.
    """

    def test_id_with_a_path_separator_is_reported(self):
        # The "com/example" from PluginManifestTest.invalidIdRejected.
        self._manifest('{"schema":1,"id":"com.probe/escaped","name":"p","version":"1.0.0"}')
        self.assertIn("id", self._report())

    def test_id_that_cannot_form_a_path_is_reported(self):
        # "../evil" in the same test: the app rejects it, and packaging must not use it to build filenames either.
        self._manifest('{"schema":1,"id":"../evil","name":"p","version":"1.0.0"}')
        self.assertIn("id", self._report())

    def test_version_that_escapes_the_output_directory_is_reported(self):
        # "1.0" in PluginManifestTest.invalidSemanticVersionRejected; "../oops" is even worse.
        self._manifest('{"schema":1,"id":"com.probe.broken","name":"p","version":"../oops"}')
        self.assertIn("version", self._report())

    def test_two_part_version_is_reported(self):
        self._manifest('{"schema":1,"id":"com.probe.broken","name":"p","version":"1.0"}')
        self.assertIn("version", self._report())

    def test_id_that_is_not_a_string_is_reported(self):
        self._manifest('{"schema":1,"id":["com.probe.broken"],"name":"p","version":"1.0.0"}')
        self.assertIn("id", self._report())

    def test_the_real_plugins_still_build(self):
        # The card shape must not shut out the plugins already in the repo: both official plugins' manifests must pass.
        for name in ("com.mika.purge-lite", "mika.translate"):
            manifest = os.path.join(os.path.dirname(os.path.abspath(__file__)), name, "manifest.json")
            self.assertTrue(os.path.isfile(manifest), manifest)
            with open(manifest, encoding="utf-8") as f:
                m = json.load(f)
            self.assertTrue(build.ID_PATTERN.match(m["id"]), m["id"])
            self.assertTrue(build.VERSION_PATTERN.match(m["version"]), m["version"])


class DuplicateIdTest(unittest.TestCase):
    """Two plugin directories declaring the same id produce the same artifact filename, so the later build silently overwrites the earlier one.

    Only one package is left in dist, and whoever built it cannot tell a plugin is missing — the overwrite happens at write time, with no
    error. On the App side the id is globally unique (files/plugins/<id>/), so a duplicate name is a manifest problem, not something the artifacts
    can be merged.
    """

    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = tmp.name
        module_root, module_dist = build.ROOT, build.DIST
        build.ROOT = self.root
        build.DIST = os.path.join(self.root, "dist")
        self.addCleanup(PackageTest._restore, module_root, module_dist)

    def test_the_second_plugin_is_reported_not_silently_merged(self):
        make_plugin(self.root, name="com.probe.alpha", version="1.0.0")
        # Different directory names but the same id in the manifest — exactly what happens when copying a directory and changing its version.
        make_plugin(self.root, name="com.probe.beta", version="2.0.0")
        with open(os.path.join(self.root, "com.probe.beta", "manifest.json"), "w",
                  encoding="utf-8") as f:
            f.write('{"schema":1,"id":"com.probe.alpha","name":"probe","version":"2.0.0",'
                    '"kind":"capability"}\n')
        with self.assertRaises(SystemExit) as caught:
            build.build()
        message = str(caught.exception.code)
        self.assertIn("com.probe.beta", message, message)
        self.assertIn("com.probe.alpha", message, message)
        self.assertNotIn("Traceback", message)

    def test_two_different_ids_still_build_two_packages(self):
        make_plugin(self.root, name="com.probe.alpha", version="1.0.0")
        make_plugin(self.root, name="com.probe.beta", version="2.0.0")
        self.assertEqual(0, build.build())
        self.assertEqual(
            ["com.probe.alpha-1.0.0.zip", "com.probe.beta-2.0.0.zip"],
            sorted(os.listdir(build.DIST)))


if __name__ == "__main__":
    unittest.main()
