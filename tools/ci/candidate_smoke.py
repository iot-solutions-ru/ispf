"""Exercise only the disposable local container bound to the loopback interface."""

from http.client import IncompleteRead
import json
import sys
import time
from urllib.error import URLError
from urllib.parse import urlencode
from urllib.request import Request, urlopen

DEVICE = "root.platform.devices.demo-sensor-01"


def request(port, path, *, token=None, method="GET", data=None):
    headers = {}
    if token:
        headers["Authorization"] = "Bearer " + token
    if data is not None:
        headers["Content-Type"] = "application/json"
        data = json.dumps(data).encode()
    req = Request(f"http://127.0.0.1:{int(port)}{path}", data, headers, method=method)
    with urlopen(req, timeout=10) as response:
        return response.read().decode() if path == "/" else json.load(response)


def check(port, version):
    for _ in range(120):
        try:
            if request(port, "/actuator/health").get("status") == "UP":
                break
        except (URLError, TimeoutError, ConnectionError, IncompleteRead, json.JSONDecodeError):
            pass
        time.sleep(1)
    else:
        raise RuntimeError("Candidate health check timed out")
    if request(port, "/api/v1/info").get("version") != version:
        raise RuntimeError("Unexpected server version")
    if 'id="root"' not in request(port, "/"):
        raise RuntimeError("Missing embedded web console")
    if request(port, "/api/v1/auth/config").get("mode") != "local":
        raise RuntimeError("Expected the isolated local profile")
    token = request(port, "/api/v1/auth/login", method="POST",
                    data={"username": "admin", "password": "admin"})["token"]
    device = request(port, "/api/v1/drivers/runtime/start?devicePath=" + DEVICE,
                     method="POST", token=token)
    if device.get("driverId") != "virtual" or not device.get("connected"):
        raise RuntimeError("Virtual sensor did not start")
    params = urlencode({"path": DEVICE, "name": "temperature", "field": "value", "limit": 1})
    for _ in range(60):
        history = request(port, "/api/v1/objects/by-path/variables/history?" + params, token=token)
        if history.get("objectPath") != DEVICE or not isinstance(history.get("samples"), list):
            raise RuntimeError("Unexpected historian response")
        if history["samples"]:
            break
        time.sleep(1)
    else:
        raise RuntimeError("No temperature history samples")
    print(f"Candidate {version}: health, UI, login, virtual driver and history passed")


if __name__ == "__main__":
    check(int(sys.argv[1]), sys.argv[2])
