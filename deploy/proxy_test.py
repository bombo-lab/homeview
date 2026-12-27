"""도커 소켓 프록시 테스트 (SPEC-HV-001 AC-11, AC-14).

deploy/compose.yml의 proxy를 임시 이름과 임시 망으로 띄우고, 시험용 컨테이너를 조회한다.
도커가 있는 리눅스에서 실행한다: python3 deploy/proxy_test.py

실패 기록이 공개될 수 있다. 시험용이 아닌 컨테이너의 응답은 출력하지 않는다.
"""

import http.client
import json
import os
import pathlib
import socket
import subprocess
import tempfile
import unittest

COMPOSE = pathlib.Path(__file__).with_name("compose.yml")
PROJECT = f"hv-proxy-test-{os.getpid()}"
TARGET = f"{PROJECT}-target"
COMPOSE_LABELS = {"com.docker.compose.project": "hv-sample", "com.docker.compose.project.config_files": "/sample.yml"}

# 운영 중인 homeview와 이름이 겹치지 않게 바꾼다.
OVERRIDE = f"""
services:
  proxy:
    container_name: {PROJECT}-proxy
    restart: "no"
networks:
  internal:
    name: {PROJECT}
"""


def docker(*args):
    return subprocess.run(["docker", *args], check=True, capture_output=True, text=True).stdout.strip()


class DockerSocket(http.client.HTTPConnection):
    def __init__(self):
        super().__init__("localhost", timeout=10)

    def connect(self):
        self.sock = socket.socket(socket.AF_UNIX)
        self.sock.connect("/var/run/docker.sock")


def send(connection, method, path):
    try:
        connection.request(method, path)
        response = connection.getresponse()
        return response.status, response.read().decode(errors="replace")
    finally:
        connection.close()


def direct(path):
    return json.loads(send(DockerSocket(), "GET", path)[1])


class ProxyTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.directory = tempfile.TemporaryDirectory()
        cls.addClassCleanup(cls.directory.cleanup)
        override = pathlib.Path(cls.directory.name) / "override.yml"
        override.write_text(OVERRIDE)
        cls.compose = ["compose", "-p", PROJECT, "-f", str(COMPOSE), "-f", str(override)]
        cls.addClassCleanup(docker, *cls.compose, "down", "--volumes", "--timeout", "1")
        docker(*cls.compose, "up", "-d", "--no-deps", "--wait", "--wait-timeout", "60", "proxy")
        cls.address = docker(
            "inspect", "-f", "{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}", f"{PROJECT}-proxy"
        )

        labels = {**COMPOSE_LABELS, "sample.extra": "not-used-by-app"}
        cls.addClassCleanup(subprocess.run, ["docker", "rm", "-fv", TARGET], capture_output=True)
        docker(
            *["run", "-d", "--name", TARGET, "--network", PROJECT, "--network-alias", "sample"],
            *["-v", "/sample-data", "-p", "127.0.0.1::80"],
            *["--health-cmd", "true", "--health-interval", "1s"],
            *[item for key, value in labels.items() for item in ("--label", f"{key}={value}")],
            "nginx:1.30.9-alpine",
        )
        subprocess.run(
            ["sh", "-c", f"until docker inspect -f '{{{{.State.Health.Status}}}}' {TARGET} | grep -qx healthy; do sleep 0.5; done"],
            check=True,
            timeout=30,
        )

    def ask(self, path, method="GET"):
        return send(http.client.HTTPConnection(self.address, 2375, timeout=10), method, path)

    def read(self, path):
        status, body = self.ask(path)
        self.assertEqual(status, 200, path)
        return json.loads(body)

    def target_summary(self):
        return next(item for item in self.read("/containers/json?all=1") if item["Names"] == [f"/{TARGET}"])

    # 배포

    def test_changed_settings_recreate_container(self):
        """compose는 이 해시가 바뀔 때만 컨테이너를 다시 만든다."""
        changed = pathlib.Path(self.directory.name) / "changed.yml"
        for old in ("worker_processes 1;", "'PrivatePort'"):
            with self.subTest(old):
                text = COMPOSE.read_text()
                self.assertEqual(text.count(old), 1)
                changed.write_text(text.replace(old, old + " "))
                hashes = [docker("compose", "-f", str(f), "config", "--hash", "proxy") for f in (COMPOSE, changed)]
                self.assertNotEqual(*hashes)

    # 앱이 읽는 값

    def test_list_returns_every_container(self):
        ids = {item["Id"] for item in self.read("/containers/json?all=1")}
        self.assertTrue(ids == {item["Id"] for item in direct("/containers/json?all=1")}, "컨테이너 목록이 다르다")

    def test_list_keeps_fields_that_app_reads(self):
        original = next(i for i in direct("/containers/json?all=1") if i["Names"] == [f"/{TARGET}"])
        network = original["NetworkSettings"]["Networks"][PROJECT]
        expected = {key: original[key] for key in ("Id", "Names", "Image", "State")}
        expected["Labels"] = COMPOSE_LABELS
        expected["Ports"] = original["Ports"]
        expected["Mounts"] = [
            {key: mount[key] for key in ("Type", "Name", "Source", "Destination", "RW")} for mount in original["Mounts"]
        ]
        expected["Health"] = {"Status": "healthy"}
        expected["NetworkSettings"] = {
            "Networks": {PROJECT: {"IPAddress": network["IPAddress"], "Aliases": network["Aliases"]}}
        }
        self.assertEqual(self.target_summary(), expected)

    def test_inspect_returns_state_only(self):
        state = direct(f"/containers/{TARGET}/json")["State"]
        expected = {"State": {"Running": True, "StartedAt": state["StartedAt"], "Health": {"Status": "healthy"}}}
        for name in (TARGET, self.target_summary()["Id"]):
            self.assertEqual(self.read(f"/containers/{name}/json"), expected)

    def test_inspect_without_healthcheck_has_no_health(self):
        name = f"{PROJECT}-plain"
        self.addCleanup(docker, "rm", "-fv", name)
        docker("create", "--name", name, "nginx:1.30.9-alpine")
        self.assertEqual(
            self.read(f"/containers/{name}/json"), {"State": {"Running": False, "StartedAt": "0001-01-01T00:00:00Z"}}
        )

    def test_networks_keep_fields_that_app_reads(self):
        def fields(item):
            config = [{"Subnet": entry.get("Subnet")} for entry in item["IPAM"]["Config"] or []]
            return item["Name"], item["Driver"], config

        networks = self.read("/networks")
        self.assertTrue(all(set(item) == {"Name", "Driver", "IPAM"} for item in networks), "필드가 더 있다")
        self.assertTrue(
            sorted(map(fields, networks), key=str) == sorted(map(fields, direct("/networks")), key=str), "값이 다르다"
        )

    def test_missing_container_is_404(self):
        self.assertEqual(self.ask(f"/containers/{PROJECT}-missing/json")[0], 404)

    # 허용하지 않은 요청

    def test_other_paths_are_rejected(self):
        for path in (
            f"/containers/{TARGET}",
            f"/containers/{TARGET}/",
            f"/containers/{TARGET}/stats",
            f"/containers/{TARGET}/json/",
            f"/v1.44/containers/{TARGET}/json",
            f"/containers/{TARGET}/json/../stats",
            f"/containers/{TARGET}%2Fstats",
            f"/containers/{TARGET}/stats%3Fx=/json",
            f"/networks/{PROJECT}",
            "/version",
            "/volumes",
            "/",
        ):
            with self.subTest(path):
                self.assertEqual(self.ask(path)[0], 403)

    def test_internal_path_is_not_served(self):
        self.assertEqual(self.ask("/docker/version")[0], 404)

    def test_other_methods_are_rejected(self):
        for method in ("POST", "PUT", "DELETE", "HEAD"):
            for path in ("/containers/json", f"/containers/{TARGET}", f"/containers/{TARGET}/restart"):
                with self.subTest(f"{method} {path}"):
                    self.assertEqual(self.ask(path, method)[0], 403)


if __name__ == "__main__":
    unittest.main()
