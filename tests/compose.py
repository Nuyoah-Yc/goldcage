"""Run with python tests/compose.py. Only invokes docker compose config."""

import json
import os
from pathlib import Path
import re
import secrets
import shutil
import subprocess
import tempfile
import unittest


ROOT = Path(__file__).resolve().parents[1]
SECCOMP = "security/chromium-seccomp.json"
DIGEST = r"@sha256:[0-9a-f]{64}$"


class ComposeTests(unittest.TestCase):
    def setUp(self):
        # No local .env, Compose override, Docker context or real proxy config.
        temp = tempfile.TemporaryDirectory(prefix="goldcage-config-")
        self.addCleanup(temp.cleanup)
        self.directory = Path(temp.name)
        for name in ("compose.yaml", "compose.dmi.yaml", "linux/compose.linux.yaml", "desktop/Dockerfile",
                     "proxy/resolv.conf", SECCOMP):
            target = self.directory / name
            target.parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(ROOT / name, target)
        system = {
            "PATH", "PATHEXT", "HOME", "USERPROFILE", "SYSTEMROOT", "PROGRAMFILES",
            "APPDATA", "LOCALAPPDATA", "TEMP", "TMP", "WINDIR", "SYSTEMDRIVE", "COMSPEC",
        }
        self.env = {k: v for k, v in os.environ.items() if k.upper() in system}
        self.env["DOCKER_CONFIG"] = str(self.directory / "docker-config")

    def config(self, project, port, user, password, dmi=False, linux=False):
        env = dict(self.env, BOX_HOSTNAME=project, DATA_VOLUME=f"{project}_config",
                   DESKTOP_PORT=str(port), DESKTOP_USER=user)
        if password is not None:
            env["DESKTOP_PASSWORD"] = password
        cmd = ["docker", "compose", "-p", project, "-f", "compose.yaml"]
        if linux:
            cmd.extend(["-f", "linux/compose.linux.yaml"])
        if dmi:
            cmd.extend(["-f", "compose.dmi.yaml"])
        # Never log the rendered model. It includes the synthetic password.
        return subprocess.run(cmd + ["config", "--format", "json"], env=env,
                              cwd=self.directory, capture_output=True, timeout=30)

    def test_linux_host_gateway(self):
        self.env.update(COMPOSE_PROFILES="mihomo", MIHOMO_SECRET=secrets.token_hex(24))
        result = self.config("gc-linux", 3000, "desktop", secrets.token_hex(24), dmi=True, linux=True)
        self.assertEqual(result.returncode, 0, "Linux Compose configuration failed")
        services = json.loads(result.stdout)["services"]
        for section in (services["net"], services["desktop"]["build"], services["mihomo"]):
            hosts = section["extra_hosts"]
            if isinstance(hosts, list):
                hosts = dict(re.split("[:=]", item, maxsplit=1) for item in hosts)
            self.assertEqual(hosts["host.docker.internal"], "host-gateway")
        self.assertEqual(services["desktop"]["network_mode"], "service:net")
        self.assertEqual(services["net"]["ports"][0]["host_ip"], "127.0.0.1")

    def test_mihomo_profile(self):
        secret = secrets.token_hex(24)
        self.env.update(COMPOSE_PROFILES="mihomo", MIHOMO_SECRET=secret,
                        DESKTOP_BIND="0.0.0.0", MIHOMO_PANEL_PORT="19091",
                        MIHOMO_DASHBOARD_PORT="19092")
        result = self.config("gc-managed", 3000, "desktop", secrets.token_hex(24))
        self.assertEqual(result.returncode, 0)
        stack = json.loads(result.stdout)["services"]
        self.assertEqual({(port["host_ip"], int(port["published"]), port["target"])
                          for port in stack["mihomo"]["ports"]},
                         {("127.0.0.1", 19091, 9080), ("127.0.0.1", 19092, 9090)})
        self.assertNotIn("MIHOMO_SECRET", stack["desktop"]["environment"])
        self.assertEqual(stack["mihomo"]["secrets"][0]["source"], "mihomo_secret")
        self.assertEqual(stack["mihomo"]["volumes"][0]["target"], "/data")

    def test_password_required(self):
        for password in (None, ""):
            with self.subTest(missing=password is None):
                result = self.config("gc-empty", 3000, "", password)
                self.assertNotEqual(result.returncode, 0)
                self.assertTrue(b"DESKTOP_PASSWORD" in result.stderr)

    def test_lan(self):
        self.env.update(DESKTOP_BIND="0.0.0.0", DESKTOP_ALLOWED_ORIGINS="")
        result = self.config("gc-lan", 3100, "desktop", secrets.token_hex(24))
        self.assertEqual(result.returncode, 0)
        services = json.loads(result.stdout)["services"]
        self.assertEqual(services["net"]["ports"][0]["host_ip"], "0.0.0.0")
        self.assertEqual(services["desktop"]["environment"]["SELKIES_ALLOWED_ORIGINS"], "")
        self.assertEqual(services["desktop"]["environment"]["SELKIES_ENABLE_BASIC_AUTH"], "true")

    def test_desktop_timezone(self):
        for timezone in (None, "", "America/New_York"):
            with self.subTest(timezone=timezone):
                if timezone is not None:
                    (self.directory / ".env").write_text(f"BOX_TZ={timezone}\n", encoding="utf-8")
                result = self.config("gc-timezone", 3000, "desktop", secrets.token_hex(24))
                self.assertEqual(result.returncode, 0, "docker compose config failed")
                env = json.loads(result.stdout)["services"]["desktop"]["environment"]
                self.assertEqual(env["TZ"], timezone or "America/Los_Angeles")

    def test_media_forwarding(self):
        for value in (None, "demand"):
            with self.subTest(value=value):
                if value:
                    (self.directory / ".env").write_text(
                        f"SELKIES_MICROPHONE_ON_START={value}\nSELKIES_WEBCAM_ON_START={value}\n", encoding="utf-8")
                result = self.config("gc-media", 3000, "desktop", secrets.token_hex(24))
                self.assertEqual(result.returncode, 0, "docker compose config failed")
                env = json.loads(result.stdout)["services"]["desktop"]["environment"]
                self.assertEqual(env["SELKIES_MICROPHONE_ON_START"], value or "false")
                self.assertEqual(env["SELKIES_WEBCAM_ON_START"], value or "false")

    def test_admin_console(self):
        # 管理后台不依赖 .env；对外只有后台网页和桌面入口两个端口，另有一个只监听本机的桌面入口；只有后端能访问 Docker。
        shutil.copyfile(ROOT / "compose.admin.yaml", self.directory / "compose.admin.yaml")

        def config(*options):
            result = subprocess.run(["docker", "compose", "-f", "compose.admin.yaml", *options, "config", "--format", "json"],
                                    env=self.env, cwd=self.directory, capture_output=True, timeout=30)
            self.assertEqual(result.returncode, 0, "Admin Compose configuration failed")
            return json.loads(result.stdout)

        # 虚拟网络服务默认不启动，也不能让其他服务依赖它；下面连同它一起检查。
        self.assertEqual(sorted(config()["services"]), ["backend", "entry", "frontend", "postgres", "redis"])
        model = config("--profile", "network")
        services = model["services"]
        published = {(name, port["host_ip"], port["published"], port["target"])
                     for name, service in services.items() for port in service.get("ports", [])}
        self.assertEqual(published, {("frontend", "0.0.0.0", "5173", 80), ("entry", "0.0.0.0", "5443", 8443),
                                     ("entry", "127.0.0.1", "5444", 8080)})
        # 后端按标签找入口；入口不在后台的网络里，网络名要排在桌面网络前面。
        self.assertEqual(services["entry"]["labels"]["goldcage.entry"], "goldcage-admin")
        self.assertEqual(services["backend"]["environment"]["DESKTOP_ENTRY"], "goldcage-admin")
        self.assertEqual(list(services["entry"]["networks"]), ["entry"])
        self.assertLess(model["networks"]["entry"]["name"], "goldcage-")
        sockets = [name for name, service in services.items()
                   if any(volume["target"] == "/var/run/docker.sock" for volume in service.get("volumes", []))]
        self.assertEqual(sockets, ["backend"])
        # 虚拟网络服务只有后端能访问，没有额外权限；桌面用同一个镜像，不用另外下载。
        members = [name for name, service in services.items() if "zerotier" in service.get("networks", {})]
        self.assertEqual(sorted(members), ["backend", "zerotier"])
        self.assertEqual(list(services["zerotier"]["networks"]), ["zerotier"])
        self.assertEqual(services["zerotier"]["cap_drop"], ["ALL"])
        source = ROOT / "scaffold-system/scaffold-modules/src/main/kotlin/com/scaffold/modules/desktop/service/DesktopNetwork.kt"
        self.assertIn(f'"{services["zerotier"]["image"]}"', source.read_text(encoding="utf-8"))
        # 备份要落在宿主机目录，不能只存在 Docker 的数据卷里；所有容器的日志都有上限。
        backups = [volume for volume in services["backend"]["volumes"] if volume["target"] == "/backups"]
        self.assertEqual([(volume["type"], Path(volume["source"]).name) for volume in backups], [("bind", "backups")])
        for name, service in services.items():
            self.assertEqual(service["logging"]["options"], {"max-size": "10m", "max-file": "3"}, name)

    def test_pinned_base_and_profile(self):
        dockerfile = (self.directory / "desktop/Dockerfile").read_text(encoding="utf-8")
        self.assertRegex(dockerfile, re.compile(r"^ARG BASE_IMAGE=\S+" + DIGEST, re.M))
        profile = json.loads((self.directory / SECCOMP).read_bytes())
        self.assertEqual(profile["defaultAction"], "SCMP_ACT_ERRNO")
        self.assertTrue(profile["syscalls"])

    def test_process_limit(self):
        engine = ROOT / "scaffold-system/scaffold-modules/src/main/kotlin/com/scaffold/modules/desktop/engine/DockerContainerEngine.kt"
        limit = re.search(r"MAX_PROCESSES = ([\d_]+)", engine.read_text(encoding="utf-8")).group(1).replace("_", "")
        result = self.config("gc-pids", 3000, "desktop", secrets.token_hex(24))
        self.assertEqual(result.returncode, 0, "Compose configuration failed")
        self.assertEqual(str(json.loads(result.stdout)["services"]["desktop"]["pids_limit"]), limit)

    def test_isolated_instances(self):
        previous_volumes = set()
        for project, port, user, dmi in (("gc-one", 3000, "", False),
                                         ("gc-two", 3100, "custom-user", True)):
            with self.subTest(project=project):
                password = secrets.token_hex(24)
                result = self.config(project, port, user, password, dmi)
                self.assertEqual(result.returncode, 0, "docker compose config failed")
                model = json.loads(result.stdout)
                self.assertEqual(model["name"], project)
                net = model["services"]["net"]
                desktop = model["services"]["desktop"]
                env = desktop["environment"]
                self.assertEqual(env["CUSTOM_USER"], user or "desktop")
                self.assertTrue(env["PASSWORD"] == password, "Desktop password mismatch")
                self.assertEqual(env["SELKIES_ENABLE_BASIC_AUTH"], "true")
                self.assertEqual(env["SELKIES_COMMAND_ENABLED"], "false")
                self.assertEqual(set(env["SELKIES_ALLOWED_ORIGINS"].split(",")),
                                 {f"http://127.0.0.1:{port}", f"http://localhost:{port}"})
                self.assertFalse(desktop.get("privileged") or desktop.get("cap_add"))
                self.assertEqual(desktop["security_opt"], [f"seccomp=./{SECCOMP}"])
                self.assertEqual(desktop["image"], "goldcage-desktop:3")
                self.assertRegex(net["image"], DIGEST)
                self.assertEqual(desktop["network_mode"], "service:net")
                self.assertEqual(desktop["depends_on"]["net"]["condition"], "service_healthy")
                self.assertTrue(net["healthcheck"]["test"])
                self.assertIn("plasmashell|xfce4-session", desktop["healthcheck"]["test"])
                self.assertFalse(desktop.get("ports"))
                self.assertEqual(len(net["ports"]), 1)
                binding = net["ports"][0]
                self.assertEqual(binding["host_ip"], "127.0.0.1")
                self.assertEqual(int(binding["published"]), port)
                self.assertEqual(binding["target"], 3000)
                self.assertEqual(any(path.startswith("/sys/devices/virtual/dmi/id:")
                                     for path in desktop.get("tmpfs", [])), dmi)

                mounts = {m["target"]: m for m in desktop["volumes"]}
                names = set()
                for path in ("/config", "/skills", "/workspace/Desktop",
                             "/workspace/Downloads", "/workspace/code"):
                    mount = mounts[path]
                    self.assertEqual(mount["type"], "volume")
                    volume = model["volumes"][mount["source"]]
                    names.add(volume["name"])
                    if path == "/config":
                        self.assertTrue(volume["external"])
                        self.assertEqual(volume["name"], f"{project}_config")
                self.assertEqual(len(names), 5)
                self.assertTrue(names.isdisjoint(previous_volumes), "Shared instance volume")
                previous_volumes.update(names)


if __name__ == "__main__":
    unittest.main()
