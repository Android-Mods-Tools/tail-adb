import io
import unittest
import zipfile

from tools.package_release import verify_native_libraries


class ReleaseLibrariesTest(unittest.TestCase):
    libraries = {f"lib/arm64-v8a/libtailadb_{name}.so" for name in ("exec", "policy", "su")}

    def verify(self, files):
        apk = io.BytesIO()
        with zipfile.ZipFile(apk, "w") as archive:
            for path in files | {"AndroidManifest.xml", "assets/LICENSES.txt"}:
                archive.writestr(path, b"test")
        verify_native_libraries(apk)

    def test_arm64_only(self):
        self.verify(self.libraries)

    def test_all_three_libraries_are_required(self):
        for path in self.libraries:
            with self.subTest(path=path), self.assertRaisesRegex(RuntimeError, "Missing"):
                self.verify(self.libraries - {path})

    def test_other_abis_are_rejected_even_for_unrelated_files(self):
        for path in ("lib/x86_64/libtailadb_exec.so", "lib/armeabi-v7a/other.so", "lib/x86/"):
            with self.subTest(path=path), self.assertRaisesRegex(RuntimeError, "Unexpected"):
                self.verify(self.libraries | {path})
