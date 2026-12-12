import importlib.util
import pathlib
import unittest

spec = importlib.util.spec_from_file_location(
    "check_manifest_permissions", pathlib.Path(__file__).with_name("check-manifest-permissions.py")
)
module = importlib.util.module_from_spec(spec)
spec.loader.exec_module(module)


def manifest(*names):
    lines = "\n".join(f'<uses-permission android:name="{n}" />' for n in names)
    return f'<manifest xmlns:android="http://schemas.android.com/apk/res/android">\n{lines}\n<application/></manifest>'


GOOD = (
    "android.permission.CAMERA",
    "android.permission.SYSTEM_ALERT_WINDOW",
    "android.permission.POST_NOTIFICATIONS",
    "com.hereliesaz.barcodencrypt.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION",
)


class CheckManifestPermissions(unittest.TestCase):
    def test_the_expected_set_passes(self):
        self.assertEqual([], module.check(manifest(*GOOD)))

    def test_internet_is_refused(self):
        problems = module.check(manifest(*GOOD, "android.permission.INTERNET"))
        self.assertEqual(["INTERNET must not be in the merged manifest"], problems)

    def test_an_unlisted_permission_is_refused(self):
        problems = module.check(manifest(*GOOD, "android.permission.RECORD_AUDIO"))
        self.assertEqual(1, len(problems))
        self.assertIn("RECORD_AUDIO", problems[0])

    def test_other_packages_signature_permissions_are_not_waved_through(self):
        problems = module.check(manifest(*GOOD, "com.example.other.PERMISSION"))
        self.assertEqual(1, len(problems))

    def test_a_missing_required_permission_is_reported(self):
        problems = module.check(manifest("android.permission.CAMERA"))
        self.assertEqual(2, len(problems))

    def test_foreground_service_is_not_allowed(self):
        problems = module.check(manifest(*GOOD, "android.permission.FOREGROUND_SERVICE"))
        self.assertEqual(1, len(problems))


if __name__ == "__main__":
    unittest.main()
