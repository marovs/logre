import unittest

from no_secrets import problems


class NoSecrets(unittest.TestCase):
    def found(self, name, content=b""):
        return list(problems([name], lambda _: content))

    def test_files_that_are_secrets(self):
        for name in ("google-services.json", "app/src/release/google-services.json", "a/logre-key.p12", "x.JKS",
                     "logre-1.apk", "app/keystore.properties"):
            self.assertTrue(self.found(name), name)

    def test_secrets_in_other_files(self):
        for content in (b'"AIza' + b"x" * 35 + b'"', b"-----BEGIN " + b"PRIVATE KEY-----", b"1//0" + b"x" * 40,
                        b"store" + b'Password = "x"'):
            self.assertTrue(self.found("notes.md", content), content[:8])

    def test_never_shows_what_it_found(self):
        self.assertNotIn("xxxxx", str(self.found("notes.md", b"AIza" + b"x" * 35)))

    def test_ordinary_files(self):
        self.assertEqual([], self.found("README.md", b"Put google-services.json in the folder. Password: ask."))


if __name__ == "__main__":
    unittest.main()
