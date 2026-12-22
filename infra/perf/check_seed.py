"""Integration test with a fresh Compose project and a disposable MySQL volume."""
from argparse import Namespace
import secrets
import subprocess
import unittest

from seed import HERE, compose, run


class SeedTest(unittest.TestCase):
    def test_repeatability(self):
        project = "sunnytech-seed-test-" + secrets.token_hex(8)

        def docker(*args):
            subprocess.run([*compose(project), *args], cwd=HERE, check=True)

        self.addCleanup(docker, "down", "--volumes")
        docker("up", "-d", "--wait", "api")
        docker("stop", "api")
        args = Namespace(members=25, plants=3, trades=107, hours=48,
                         seed=140, reset=False, verify=False)
        first = run(args, project)
        with self.assertRaisesRegex(SystemExit, "seed_guard"):
            run(args, project)  # Existing rows require explicit reset.
        args.verify = True
        self.assertEqual(first, run(args, project))
        args.verify, args.reset = False, True
        self.assertEqual(first, run(args, project))
        args.seed += 1
        self.assertNotEqual(first.splitlines()[1], run(args, project).splitlines()[1])
        args.trades = 1
        run(args, project)  # Some members and plants have no trades.
        docker("exec", "-T", "mysql", "sh", "-ec",
               'MYSQL_PWD="$MYSQL_PASSWORD" mysql -uperf sunnytech_perf -e '
               '"UPDATE account SET balance_krw=balance_krw+1 WHERE id=1"')
        args.verify, args.reset = True, False
        with self.assertRaisesRegex(SystemExit, "FAIL"):
            run(args, project)


if __name__ == "__main__":
    unittest.main()
