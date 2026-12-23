"""Exercise real scheduling on an isolated, FCM-disabled localhost API. No SMS calls."""
import json
import secrets
import time
import uuid
from urllib.request import Request, urlopen


def call(path, token=None, body=None, method=None):
    headers = {"Content-Type": "application/json"}
    if token:
        headers["Authorization"] = "Bearer " + token
    data = json.dumps(body).encode() if body is not None else None
    request = Request("http://127.0.0.1:8080" + path, data, headers, method=method)
    with urlopen(request, timeout=10) as response:
        return json.loads(response.read() or b"null")


def register():
    return call("/auth/register", body={
        "name": "Simulated", "email": str(uuid.uuid4()) + "@example.org",
        "password": secrets.token_urlsafe(18)
    })["access"]


def until(fn, limit):
    end = time.monotonic() + limit
    while time.monotonic() < end:
        if fn():
            return
        time.sleep(1)
    raise AssertionError("Expected transition not observed before timeout")


sender, first, second = register(), register(), register()
for priority, person in enumerate((first, second), 1):
    code = call("/me/pair", person, {})["code"]
    call("/contacts", sender, {
        "name": "Simulated", "phone": "+1202555010" + str(priority),
        "priority": priority, "pairCode": code
    })
call("/rule", sender, {"seconds": 30}, "PUT")
incident = str(uuid.uuid4())
call("/timers", sender, {"id": incident, "dueAt": int(time.time() * 1000) + 5000})
until(lambda: call("/inbox", first), 20)
assert not call("/inbox", second)
assert call("/timers/" + incident, sender)["state"] == "EXPIRED"
print("Timer expired and only the primary contact has an inbox item.", flush=True)
until(lambda: call("/inbox", second), 50)
call("/inbox/" + incident + "/ack", second, {})
assert not call("/inbox", first)
assert call("/alerts/" + incident, sender)["alert"]["state"] == "ACKNOWLEDGED"
assert len(call("/alerts", sender)) == 1
call("/alerts/" + incident + "/resolve", sender, {})
for token in (first, second, sender):
    call("/logout", token, {})
print("Secondary escalation, acknowledgement, single alert and resolution verified.")
