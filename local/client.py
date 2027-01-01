# Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
"""Calls the API of the local application."""
import json
import time
import urllib.error
import urllib.parse
import urllib.request

BASE = "http://localhost:8080/api"


def call(method, path, body=None, role="Admin", expect=None):
    request = urllib.request.Request(BASE + path, method=method, data=None if body is None else json.dumps(body).encode(),
                                     headers={"Content-Type": "application/json", "X-Dev-Role": role})
    try:
        with urllib.request.urlopen(request, timeout=60) as response:
            status, text = response.status, response.read().decode()
    except urllib.error.HTTPError as error:
        status, text = error.code, error.read().decode()
    if expect is not None:
        assert status == expect, f"{method} {path}: expected {expect}, got {status} {text}"
        return text
    assert 200 <= status < 300, f"{method} {path}: {status} {text}"
    return json.loads(text) if text else None


def raw(method, path, data=None, role="Admin"):
    """Sends or receives a file. Returns its data and the name it was given."""
    request = urllib.request.Request(BASE + path, method=method, data=data, headers={"Content-Type": "application/octet-stream", "X-Dev-Role": role})
    with urllib.request.urlopen(request, timeout=60) as response:
        return response.read(), response.headers.get("Content-Disposition") or ""


def step(name, kind, code, connection=None, after=(), fmt=None):
    return {"id": name, "name": None, "type": kind, "connection": connection, "code": code, "format": fmt, "dependsOn": list(after)}


def start(tool_id, inputs=None, version=1, role="Admin"):
    return call("POST", "/runs", {"toolId": tool_id, "version": version, "inputs": inputs or {}}, role)["id"]


def finish(run_id, limit=60):
    deadline = time.time() + limit
    while time.time() < deadline:
        detail = call("GET", f"/runs/{run_id}")
        if detail["run"]["status"] in ("SUCCEEDED", "FAILED", "CANCELLED"):
            return detail
        time.sleep(1)
    raise AssertionError(f"Run did not finish: {detail}")


def rows(run_id, name, query=""):
    return call("GET", f"/runs/{run_id}/steps/{name}/rows{query}")


def choices(name, environment, role="Admin", limit=60):
    """Waits for a shared list to load."""
    query = urllib.parse.urlencode({"name": name, "environment": environment})
    deadline = time.time() + limit
    while time.time() < deadline:
        found = call("GET", f"/lists/choices?{query}", role=role)
        if not found["loading"]:
            assert found["items"], found
            return [item["value"] for item in found["items"]]
        time.sleep(1)
    raise AssertionError(f"List {name} did not load")


def wait_for_sources(limit=120):
    """Waits for the functions to publish the sample data sources. After a sudden stop, their timer only starts again after a minute or so."""
    deadline = time.time() + limit
    while time.time() < deadline:
        if {"sales", "app_reference", "cube", "files"} <= {source["name"] for source in call("GET", "/data-sources")}:
            return
        time.sleep(1)
    raise AssertionError("The functions did not publish their data sources")
