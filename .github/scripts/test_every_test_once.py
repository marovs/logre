import tempfile
import unittest
from pathlib import Path
from xml.sax.saxutils import quoteattr

from every_test_once import problems

EVERY = [("app.One", "a"), ("app.One", "b"), ("app.Two", 'c[1 & "x" <y>]'), ("app.Two", "d")]


def runner_list(tests, promised=None, codes=("1", "0"), end="INSTRUMENTATION_CODE: -1"):
    lines = []
    for name, test in tests:
        for code in codes:
            lines += [
                f"INSTRUMENTATION_STATUS: class={name}",
                f"INSTRUMENTATION_STATUS: numtests={len(tests) if promised is None else promised}",
                f"INSTRUMENTATION_STATUS: test={test}",
                f"INSTRUMENTATION_STATUS_CODE: {code}",
            ]
    return "\n".join([*lines, end])


class EveryTestOnce(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.folder = Path(folder.name)

    def shard(self, shard, ran, every=None, child="", folder=None):
        target = self.folder / (folder or shard.replace("/", "-"))
        target.mkdir()
        (target / "shard.txt").write_text(f"{shard}\n")
        (target / "all-tests.txt").write_text(runner_list(EVERY) if every is None else every)
        cases = "".join(f"<testcase classname={quoteattr(c)} name={quoteattr(n)}>{child}</testcase>" for c, n in ran)
        (target / "TEST-phone.xml").write_text(f"<testsuites><testsuite>{cases}</testsuite></testsuites>")

    def assertProblem(self, text):
        found = problems(self.folder)
        self.assertTrue(any(text in problem for problem in found), found)

    def test_every_test_once(self):
        self.shard("1/2", EVERY[:3])
        self.shard("2/2", EVERY[3:])
        self.assertEqual([], problems(self.folder))

    def test_a_skipped_test_counts_as_accounted_for(self):
        self.shard("1/1", EVERY, every=runner_list(EVERY, codes=("1", "-3")), child="<skipped/>")
        self.assertEqual([], problems(self.folder))

    def test_never_ran(self):
        self.shard("1/2", EVERY[:2])
        self.shard("2/2", EVERY[3:])
        self.assertProblem("Never ran: app.Two.c[1")

    def test_ran_twice(self):
        self.shard("1/2", EVERY[:3])
        self.shard("2/2", EVERY[2:])
        self.assertProblem("Ran 2 times: app.Two.c[1")

    def test_ran_twice_on_one_shard(self):
        self.shard("1/1", [*EVERY, EVERY[0]])
        self.assertProblem("Ran 2 times: app.One.a")

    def test_not_in_the_list(self):
        self.shard("1/1", [*EVERY, ("app.New", "e")])
        self.assertProblem("Not in the full list: app.New.e")

    def test_an_empty_shard(self):
        self.shard("1/2", EVERY)
        self.shard("2/2", [])
        self.assertProblem("Shard 2/2 ran no tests")

    def test_a_missing_shard(self):
        self.shard("1/3", EVERY[:2])
        self.shard("2/3", EVERY[2:])
        self.assertProblem("Expected the results of every shard once, and got: 1/3, 2/3")

    def test_the_same_shard_twice(self):
        self.shard("1/2", EVERY[:2])
        self.shard("1/2", EVERY[2:], folder="again")
        self.assertProblem("Expected the results of every shard once")

    def test_shards_that_disagree_on_how_many_they_are(self):
        self.shard("1/2", EVERY[:2])
        self.shard("2/3", EVERY[2:])
        self.assertProblem("Expected the results of every shard once")

    def test_no_results(self):
        self.assertProblem("got: none")

    def test_lists_that_differ(self):
        self.shard("1/2", EVERY[:2])
        self.shard("2/2", EVERY[2:], every=runner_list(EVERY[:3]))
        self.assertProblem("don't have the same full list")

    def test_lists_that_cannot_be_trusted(self):
        for name, text in {
            "nothing": "",
            "crashed": runner_list(EVERY, end="INSTRUMENTATION_RESULT: shortMsg=Process crashed.\nINSTRUMENTATION_CODE: 0"),
            "cut short": runner_list(EVERY, promised=5),
            "a class that can't be read": runner_list(EVERY, codes=("1", "-2")),
            "no tests": runner_list([]),
        }.items():
            with self.subTest(name):
                self.shard("1/1", EVERY, every=text, folder=name)
                self.assertProblem("No full list from shard 1/1")

    def test_two_tests_with_the_same_name(self):
        twice = [*EVERY, EVERY[0]]
        self.shard("1/1", twice, every=runner_list(twice))
        self.assertProblem("Two tests have the same name")


if __name__ == "__main__":
    unittest.main(buffer=True)
