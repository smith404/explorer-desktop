#!/usr/bin/env python3
# Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
"""Checks the running local application from end to end. Start it first with ./local/start.sh"""
import io
import json
import subprocess
import sys
import time
import urllib.parse
import urllib.request
import zipfile
from concurrent.futures import ThreadPoolExecutor

import examples
from client import BASE, call, choices, raw, wait_for_sources, finish, rows, start, step

SUFFIX = str(int(time.time()))
FUNCTIONS = "explorer-desktop-functions-1"


def tool(name, steps, inputs=()):
    tool_id = call("POST", "/tools", {"name": f"{name} {SUFFIX}", "description": "End-to-end check"})["id"]
    saved = call("PUT", f"/tools/{tool_id}/versions/1",
                 {"revision": 1, "definition": {"schemaVersion": 1, "retention": {"days": 366}, "inputs": list(inputs), "steps": steps}})
    assert not saved["problems"], saved
    return tool_id


def all_step_types():
    text = {"label": None, "required": True}
    tool_id = tool("Exposure against limits", [
        step("trades", "SQL", "SELECT region, amount, traded FROM trade WHERE amount >= {{ minimum }} ORDER BY id", "sales"),
        step("exposure", "DAX", "EVALUATE FILTER(Exposure, Exposure[Region] <> {{ minimum }})", "cube"),
        step("limits", "STORAGE", "limits/{{ year }}.csv", "files", fmt="CSV"),
        step("breaches", "SCRIPT", """
def traded = [:].withDefault { 0G }
eachRow('trades') { traded[it.region] += it.amount }
def limits = rows('limits').collectEntries { [it.region, it.limit] }
eachRow('exposure') { emit(region: it.Region, exposure: it['Total Exposure'], traded: traded[it.Region],
    limit: limits[it.Region], breach: it['Total Exposure'] > limits[it.Region]) }""", after=("trades", "exposure", "limits")),
    ], [{"name": "minimum", "type": "DECIMAL", "defaultValue": "0", **text}, {"name": "year", "type": "INTEGER", "defaultValue": "2026", **text}])
    call("POST", f"/tools/{tool_id}/versions/1/promotion", {"target": "SANDBOX"})
    call("POST", f"/tools/{tool_id}/versions/1/promotion", {"target": "LIVE"}, expect=409)
    sandbox = start(tool_id)
    detail = finish(sandbox)
    assert detail["run"]["status"] == "SUCCEEDED", detail
    assert detail["steps"][0]["rowCount"] == 300000, detail
    late = rows(sandbox, "trades", "?offset=299990&limit=50")
    assert len(late["rows"]) == 10 and late["total"] == 300000, late
    result = {r[0]: r for r in rows(sandbox, "breaches")["rows"]}
    assert [result[k][4] for k in ("North", "South", "East")] == [True, False, True], result
    call("POST", f"/tools/{tool_id}/versions/1/promotion", {"target": "LIVE"})
    live = start(tool_id, version=None, role="ToolUser")
    assert finish(live)["run"]["status"] == "SUCCEEDED"
    assert rows(live, "trades")["total"] == 3, "Live runs must use the live data source"
    about = call("GET", f"/runs/{live}", role="ToolUser")
    assert about["run"]["keepUntil"][:4] > about["run"]["finishedAt"][:4] and not about["run"]["resultsDeletedAt"], about
    call("GET", f"/runs/{sandbox}", role="ToolUser", expect=404)


def failure_stops_later_steps():
    run = finish(start(tool("Broken", [step("bad", "SQL", "SELECT * FROM no_such_table", "sales"),
                                       step("after", "SCRIPT", "emit(a: 1)", after=("bad",))])))
    assert run["run"]["status"] == "FAILED" and "no_such_table" in run["steps"][0]["errorDetail"], run
    assert run["steps"][1]["status"] == "SKIPPED", run


def queries_are_read_only():
    run = finish(start(tool("Writer", [step("w", "SQL", "DELETE FROM trade OUTPUT deleted.id", "sales")])))
    assert "permission was denied" in run["steps"][0]["errorDetail"], run


def data_sources_keep_to_themselves():
    listed = call("GET", "/data-sources")
    assert not any(word in str(listed).lower() for word in ("sql,1433", "azurite", "tool_reader", "src_")), listed
    call("GET", "/data-sources", role="ToolUser", expect=403)
    scale = finish(start(tool("Reference", [step("a", "SQL", "SELECT code FROM reference.rating_scale", "app_reference")])))
    assert scale["run"]["status"] == "SUCCEEDED" and scale["steps"][0]["rowCount"] == 17, scale
    private = finish(start(tool("Private", [step("a", "SQL", "SELECT * FROM dbo.run", "app_reference")])))
    assert "permission was denied" in private["steps"][0]["errorDetail"], private


def scripts_are_isolated():
    script = """
def reach = { h, p -> try { new Socket().connect(new InetSocketAddress(h, p), 2000); true } catch (ignored) { false } }
emit(internet: reach('1.1.1.1', 443), sql: reach('sql', 1433), storage: reach('azurite', 10000),
     secrets: System.getenv().keySet().any { it.contains('PASSWORD') || it.startsWith('SRC_') },
     writes: (new File('/app/x').with { try { createNewFile() } catch (ignored) { false } }))"""
    run_id = start(tool("Isolation", [step("probe", "SCRIPT", script)]))
    detail = finish(run_id)
    assert detail["run"]["status"] == "SUCCEEDED", detail
    assert rows(run_id, "probe")["rows"] == [[False] * 5], rows(run_id, "probe")


def designed_tool_with_lists_and_notches():
    suffix = f" {SUFFIX}"
    tool_id, sandbox = examples.build(suffix)
    result = as_records(rows(sandbox, "stress", "?limit=500"))
    assert {r["country"] for r in result} == {"IT", "ES"} and {r["industry"] for r in result} == {"BANK"}, result
    assert {(r["country"], r["notches"]) for r in result} == {("IT", -4), ("ES", -3)}, result
    scale = choices("Rating scale" + suffix, "SANDBOX")
    for r in result:
        assert r["stressed_rating"] == scale[min(16, scale.index(r["rating"]) - r["notches"])], r
    before, after = call("GET", f"/runs/{sandbox}/steps/stress/summary?measure=SUM:loss_before&measure=SUM:loss_after")["rows"][0]
    assert 0 < before < after, (before, after)

    form = call("GET", f"/tools/{tool_id}/form", role="ToolUser")
    assert len(form["page"]["widgets"]) > 10 and "SELECT" not in str(form), form
    inputs = examples.stress_inputs("LIVE", suffix)
    live = start(tool_id, {**inputs, "countries": [], "country_notches": [], "regions": ["Asia Pacific"]}, None, "ToolUser")
    assert finish(live)["run"]["status"] == "SUCCEEDED"
    assert {r["country"] for r in as_records(rows(live, "stress", "?limit=500"))} == {"JP", "AU", "SG", "IN"}
    for wrong, reason in (({"countries": ["XX"], "country_notches": []}, "not one of the choices"), ({"regions": ["Americas"]}, "not one of the choices"),
                          ({"cob_date": "2026-12-05"}, "not one of the choices"), ({"country_notches": [{"key": "IT", "notch": -99}]}, "at least -16")):
        text = call("POST", "/runs", {"toolId": tool_id, "version": None, "inputs": {**inputs, **wrong}}, "ToolUser", expect=400)
        assert reason in text, text


def steps_feed_later_queries():
    """Choices make a query, a script changes its result, and later queries use what the script made."""
    suffix = f" {SUFFIX}"
    for name in ("Business dates", "Countries"):
        examples.create_list(name, suffix + "c")
    tool_id, run_id = examples.build_largest(suffix + "c")
    largest, holdings = (as_records(rows(run_id, name, "?limit=500")) for name in ("largest", "holdings"))
    assert [row["place"] for row in largest] == [1, 2, 3], largest
    assert {row["code"] for row in largest} == {row["country"] for row in holdings}, holdings
    kept = {"filter": json.dumps({"column": "code", "values": [largest[0]["code"]]})}
    clicked = rows(run_id, "holdings", "?" + urllib.parse.urlencode({"limit": 500, **kept}))
    assert 0 < clicked["total"] < len(holdings) and {row["code"] for row in as_records(clicked)} == {largest[0]["code"]}, clicked
    assert clicked["ignored"] == [] and rows(run_id, "largest", "?" + urllib.parse.urlencode({"filter": '{"column":"id","values":["1"]}'}))["ignored"] == ["id"]
    query = call("GET", f"/runs/{run_id}/steps/totals/query")["query"]
    assert "GROUP BY [country]" in query and "country IN" not in query, query
    live = start(tool_id, {"cob_date": choices("Business dates" + suffix + "c", "LIVE")[0], "breakdown": "rating", "countries": ["IT"]}, None, "ToolUser")
    assert finish(live)["run"]["status"] == "SUCCEEDED"
    assert "country IN (N'IT')" in call("GET", f"/runs/{live}/steps/totals/query")["query"]
    call("GET", f"/runs/{live}/steps/totals/query", role="ToolUser", expect=403)
    wrong = {"cob_date": choices("Business dates" + suffix + "c", "LIVE")[0], "breakdown": "id] FROM holding --"}
    assert "not one of the choices" in call("POST", "/runs", {"toolId": tool_id, "version": None, "inputs": wrong}, "ToolUser", expect=400)

    text = {"name": "smallest", "type": "INTEGER", "defaultValue": "100", "label": None, "required": True}
    chain = start(tool("SQL to script to DAX", [
        step("trades", "SQL", "SELECT region, SUM(amount) AS amount FROM trade WHERE amount > {{ smallest }} GROUP BY region", "sales"),
        step("regions", "SCRIPT", "rows('trades').sort { it.region }.each { emit(region: it.region.toUpperCase()) }", after=("trades",)),
        step("cube", "DAX", "EVALUATE FILTER(Exposure, Exposure[Region] IN {{{ regions.region }}})", "cube", after=("regions",)),
    ], [text]), {"smallest": "10"})
    assert finish(chain)["run"]["status"] == "SUCCEEDED"
    sent = call("GET", f"/runs/{chain}/steps/cube/query")["query"]
    assert sent == 'EVALUATE FILTER(Exposure, Exposure[Region] IN {"EAST", "NORTH", "SOUTH"})', sent


def tools_are_reviewed_while_they_are_built():
    query = "SELECT region FROM trade WHERE {% if region %} region IN ({{ region }}) {% endif %}"
    definition = {"schemaVersion": 1, "retention": {"days": 366}, "steps": [step("trades", "SQL", query, "sales")],
                  "inputs": [{"name": "region", "type": "TEXT", "multiple": True, "required": False}]}
    review = call("POST", "/runs/review", {"definition": definition, "cases": [{"region": ["East"]}, {"region": []}], "runId": None})
    chosen, empty = (case["steps"][0] for case in review["cases"])
    assert "region IN (N'East')" in chosen["query"] and not chosen["problem"], review
    assert "ends after 'WHERE'" in empty["problem"], review
    call("POST", "/runs/review", {"definition": definition, "cases": [], "runId": None}, role="ToolUser", expect=403)


def documents_are_made_from_results():
    suffix = f" {SUFFIX}d"
    for name in ("Business dates", "Countries"):
        examples.create_list(name, suffix)
    tool_id, _ = examples.build_report(suffix)
    inputs = {"cob_date": choices("Business dates" + suffix, "LIVE")[0], "countries": ["IT", "ES"]}
    run_id = start(tool_id, inputs, None, "ToolUser")
    detail = finish(run_id)
    assert detail["run"]["status"] == "SUCCEEDED" and detail["documents"] == ["word", "excel", "pdf"], detail
    industries = as_records(rows(run_id, "by_industry"))
    word, name = raw("GET", f"/runs/{run_id}/steps/word/document", role="ToolReader")
    assert f"Exposure%20report%20{inputs['cob_date'][:10]}.docx" in name, name
    text = zipfile.ZipFile(io.BytesIO(word)).read("word/document.xml").decode()
    assert all(f"{float(row['exposure']):,.0f}" in text for row in industries) and ", for IT, ES only" in text and "{%" not in text and "{{" not in text, text[:2000]
    excel, _ = raw("GET", f"/runs/{run_id}/steps/excel/document", role="ToolUser")
    chart = zipfile.ZipFile(io.BytesIO(excel)).read("xl/charts/chart1.xml").decode()
    assert f"$C$5:$C${4 + len(industries)}" in chart, chart
    pdf, name = raw("GET", f"/runs/{run_id}/steps/pdf/document", role="ToolReader")
    assert pdf.startswith(b"%PDF-") and len(pdf) > 10000 and ".pdf" in name, (name, pdf[:20])
    call("GET", f"/runs/{run_id}/steps/word/rows", role="ToolUser", expect=400)

    package = call("GET", f"/packages?id={tool_id}")
    uses = call("POST", "/runs/review", {"definition": call("GET", f"/tools/{tool_id}/versions/1")["definition"], "cases": [inputs], "runId": run_id})["uses"]
    assert {"word", "excel"} <= {use["step"] for use in uses if use["name"] == "cob_date"}, uses
    assert set(package["items"][0]["files"]) == {"word", "excel"} and call("POST", "/packages/check", package)[0]["action"] == "UNCHANGED"
    template = next(entry["template"]["id"] for entry in package["items"][0]["definition"]["steps"] if entry["id"] == "word")
    call("GET", f"/templates/{template}/file", role="ToolUser", expect=403)


def a_version_can_be_cancelled():
    tool_id = tool("Given up", [step("a", "SQL", "SELECT 1 AS n", "sales")])
    call("POST", f"/tools/{tool_id}/versions/1/cancellation")
    call("POST", "/runs", {"toolId": tool_id, "version": 1, "inputs": {}}, expect=409)
    assert call("POST", f"/tools/{tool_id}/versions", {"from": 1})["version"] == 2
    assert [v["stage"] for v in call("GET", f"/tools/{tool_id}/versions")] == ["DRAFT", "CANCELLED"]


def limits_are_judged_and_signed_off():
    losses = "SELECT * FROM (VALUES ('IT', 60), ('IT', 50), ('ES', 70)) t (country, loss) WHERE loss >= {{ least }}"
    tool_id = call("POST", "/tools", {"name": f"Limits {SUFFIX}", "description": "End-to-end check"})["id"]
    limit = {"name": "Per country", "step": "losses", "by": "country", "calculation": "SUM", "column": "loss", "rule": "AT_MOST", "limit": 100, "warning": 70}
    saved = call("PUT", f"/tools/{tool_id}/versions/1", {"revision": 1, "definition": {
        "schemaVersion": 1, "retention": {"days": 366}, "inputs": [{"name": "least", "label": "Least loss", "type": "INTEGER", "required": True, "defaultValue": "0"}],
        "steps": [step("losses", "SQL", losses, "sales")], "limits": [limit]}})
    assert not saved["problems"], saved
    call("POST", f"/tools/{tool_id}/versions/1/promotion", {"target": "SANDBOX"})
    detail = finish(start(tool_id))
    assert detail["run"]["outcome"] == "BREACHED" and detail["limits"][0]["worst"][0] == {"group": "IT", "value": "110"}, detail
    call("POST", f"/tools/{tool_id}/versions/1/promotion", {"target": "LIVE"})

    call("POST", f"/tools/{tool_id}/scenarios", {"name": "Large only", "inputs": {"least": "55"}, "shared": True}, "ToolUser")
    large = call("GET", f"/tools/{tool_id}/scenarios", role="ToolAdmin")[0]
    run = call("POST", "/runs", {"toolId": tool_id, "inputs": large["inputs"], "scenario": large["name"]}, "ToolUser")["id"]
    detail = finish(run)
    assert (detail["run"]["outcome"], detail["run"]["scenario"], detail["canDecide"]) == ("WARNING", "Large only", True), detail
    call("POST", f"/runs/{run}/notes", {"kind": "SIGNED_OFF", "body": "x"}, "ToolUser", expect=403)
    call("POST", f"/runs/{run}/notes", {"kind": "SIGNED_OFF", "body": "Close, but agreed"})
    assert call("GET", f"/runs/{run}")["run"]["decision"] == "SIGNED_OFF"
    used = next(t for t in call("GET", "/activity/tools?days=7") if t["id"].lower() == tool_id.lower())
    assert used["runs"] == 1 and used["breached"] == 0, used


def as_records(result):
    return [dict(zip([c["name"] for c in result["columns"]], row)) for row in result["rows"]]


def search_and_news_on_the_home_page():
    word = f"e2e{SUFFIX}"
    tool_id = tool(f"Home {word}", [step("a", "SQL", "SELECT 1 AS n", "sales")])
    page_id = examples.write("GUIDE", f"Guide {word}", "", "", f"<p>Read about <strong>{word}</strong> here</p>")
    site_id = examples.write("LINK", f"Site {word}", "", "", "https://example.com/")
    found = call("GET", f"/search?q=how+to+{word}", role="ToolUser")
    assert {(hit["kind"], hit["link"]) for hit in found} == {("GUIDE", f"/content/{page_id}"), ("LINK", "https://example.com/")}, found
    assert any(hit["link"] == f"/tools/{tool_id}/design/latest" for hit in call("GET", f"/search?q={word}"))
    run_id = start(tool_id)
    finish(run_id)
    assert run_id in [run["id"] for run in call("GET", "/runs/waiting")]
    call("POST", f"/runs/{run_id}/seen")
    assert run_id not in [run["id"] for run in call("GET", "/runs/waiting")]
    remove(page_id)
    remove(site_id)


def an_agent_can_change_a_tool():
    """Exports a tool, edits the file as a program would, and brings it back as a draft that runs."""
    assert "{{SCHEMA}}" not in call("GET", "/packages/instructions", expect=200)
    tool_id = tool(f"Agent {SUFFIX}", [step("a", "SQL", "SELECT 1 AS n", "sales")])
    package = call("GET", f"/packages?id={tool_id}")
    definition = package["items"][0]["definition"]
    definition["steps"][0]["code"] = ["SELECT n", "FROM (VALUES (1), (2), (3)) AS v (n)", "WHERE n >= {{ smallest }}"]
    definition["steps"].append({"id": "b", "type": "SCRIPT", "dependsOn": ["a"], "code": ["if (!inputs.off) {", "    emit(total: rows('a').sum { it.n } * inputs.smallest)", "}"]})
    definition["inputs"] = [{"name": "smallest", "type": "INTEGER", "defaultValue": "2"}, {"name": "off", "type": "BOOLEAN", "defaultValue": "false"}]
    assert [(o["action"], o["errors"], o["problems"]) for o in call("POST", "/packages/check", package)] == [("REPLACE_DRAFT", [], [])]
    done = call("POST", "/packages", package)[0]
    assert done["version"] == 1, done
    call("POST", f"/tools/{tool_id}/versions/1/promotion", {"target": "SANDBOX"})
    run_id = start(tool_id)
    assert finish(run_id)["run"]["status"] == "SUCCEEDED" and rows(run_id, "b")["rows"] == [[10]], rows(run_id, "b")


def remove(page_id):
    call("DELETE", f"/content/{page_id}/publication")
    call("DELETE", f"/content/{page_id}")


def guides_ask_questions():
    title = f"Which {SUFFIX}"
    page = examples.questions("a", "b")
    page_id = examples.write("QUESTIONS", title, *page[2:])
    assert page_id in [entry["id"] for entry in call("GET", "/content/library", role="ToolUser")]
    package = call("GET", f"/packages?id={page_id}")
    assert "body" not in package["items"][0]["content"] and call("POST", "/packages/check", package)[0]["action"] == "UNCHANGED"
    remove(page_id)


def largest_exposures():
    """The example tool, and a run of it in production with the same choices as an earlier run."""
    tool = next(t for t in call("GET", "/tools") if t["name"] == "Largest exposures")
    earlier = next(r for r in call("GET", f"/runs?toolId={tool['id']}") if r["status"] == "SUCCEEDED")
    run = finish(start(tool["id"], json.loads(earlier["inputs"]), version=None))["run"]
    assert (run["status"], run["environment"]) == ("SUCCEEDED", "LIVE"), run
    return tool, run


def readers_only_look():
    tool, run = largest_exposures()
    assert call("GET", f"/runs/{run['id']}/steps/totals/rows", role="ToolReader")["total"] > 0
    call("POST", "/runs", {"toolId": tool["id"], "version": None, "inputs": {}}, role="ToolReader", expect=403)
    call("POST", "/tools", {"name": "x", "description": ""}, role="ToolReader", expect=403)
    call("POST", "/content", {"kind": "ARTICLE", "title": "x"}, role="ToolAdmin", expect=403)
    for role in ("Reader", "ContentAdmin"):
        for path in ("/tools", "/runs", f"/runs/{run['id']}", f"/runs/{run['id']}/steps/totals/rows", f"/tools/{tool['id']}/form"):
            call("GET", path, role=role, expect=403)
        call("GET", "/content/library", role=role)
    me = call("GET", "/me", role="ContentAdmin,ToolUser")
    assert (me["editsTools"], me["editsContent"], me["runs"]) == (False, True, True), me


def private_runs_are_for_their_owner():
    tool, earlier = largest_exposures()
    run = call("POST", "/runs", {"toolId": tool["id"], "version": None, "inputs": json.loads(earlier["inputs"]), "privateRun": True}, role="ToolUser")["id"]
    assert finish(run)["run"]["status"] == "SUCCEEDED"
    others = ("ToolReader", "ToolAdmin", "ToolUser,Reader")
    for role in others:
        call("GET", f"/runs/{run}", role=role, expect=404)
        call("GET", f"/runs/{run}/steps/totals/rows", role=role, expect=404)
        assert run not in [r["id"] for r in call("GET", f"/runs?toolId={tool['id']}", role=role)], role
    assert run in [r["id"] for r in call("GET", "/runs?mine=true", role="ToolUser")]
    call("PUT", f"/runs/{run}/visibility", {"privateRun": False}, role="ToolUser")
    for role in others:
        assert call("GET", f"/runs/{run}/steps/totals/rows", role=role)["total"] > 0
        assert run not in [r["id"] for r in call("GET", "/runs?mine=true", role=role)], role


def content_admins_write_only_content():
    title = f"Written {SUFFIX}"
    page = call("POST", "/content", {"kind": "ARTICLE", "title": title}, role="ContentAdmin")["id"]
    call("PUT", f"/content/{page}/draft", {"version": 1, "revision": 1, "content": {"title": title, "body": "<p>Text</p>"}}, role="ContentAdmin")
    call("POST", f"/content/{page}/publication", {"version": 1, "revision": 2}, role="ContentAdmin")
    assert call("GET", f"/content/{page}", role="ToolUser")["content"]["title"] == title
    call("GET", "/data-sources", role="ContentAdmin", expect=403)
    call("POST", "/tools", {"name": title, "description": ""}, role="ContentAdmin", expect=403)
    remove(page)


def running(run_id):
    """Waits until the first step has sent its query."""
    deadline = time.time() + 60
    while call("GET", f"/runs/{run_id}")["steps"][0]["status"] != "RUNNING":
        assert time.time() < deadline, "The first step did not start"
        time.sleep(0.1)
    time.sleep(1)


def cancelling_works():
    run_id = start(tool("Slow", [step("wait", "SQL", "WAITFOR DELAY '00:00:40'; SELECT 1 AS a", "sales"),
                                 step("after", "SCRIPT", "emit(a: 1)", after=("wait",))]))
    running(run_id)
    call("POST", f"/runs/{run_id}/cancellation")
    began = time.time()
    assert finish(run_id)["run"]["status"] == "CANCELLED"
    assert time.time() - began < 15, "The query must stop at the data source"


def busy_data_sources_make_steps_wait():
    """A data source takes four queries at a time, unless it says otherwise. Others wait for their turn."""
    tool_id = tool("Busy", [step("cube", "DAX", "EVALUATE Exposure", "cube")])
    runs = [start(tool_id) for _ in range(7)]
    waiting = set()
    deadline = time.time() + 15
    while time.time() < deadline and not waiting:
        waiting = {run for run in runs if call("GET", f"/runs/{run}")["steps"][0]["waiting"]}
    assert 1 <= len(waiting) <= 3, f"{len(waiting)} of seven queries waited"
    stopped = waiting.pop()
    call("POST", f"/runs/{stopped}/cancellation")
    assert finish(stopped, 10)["run"]["status"] == "CANCELLED"
    assert {finish(run)["run"]["status"] for run in runs if run != stopped} == {"SUCCEEDED"}


def a_run_survives_when_the_functions_stop():
    """They are killed while a query runs elsewhere. Its answer waits in the queue, and the run goes on when they are back."""
    run_id = start(tool("Restart", [step("cube", "DAX", "EVALUATE Exposure", "cube"), step("after", "SCRIPT", "eachRow('cube') { emit(it) }", after=("cube",))]))
    # What the functions were doing at the very moment they stop is only done again after five minutes.
    running(run_id)
    subprocess.run(["docker", "kill", FUNCTIONS], check=True, capture_output=True)
    try:
        time.sleep(4)
        assert call("GET", f"/runs/{run_id}")["steps"][1]["status"] == "PENDING"
    finally:
        subprocess.run(["docker", "start", FUNCTIONS], check=True, capture_output=True)
    detail = finish(run_id, 120)
    assert detail["run"]["status"] == "SUCCEEDED", detail
    assert rows(run_id, "after")["total"] == rows(run_id, "cube")["total"] > 0


def long_dax_queries_can_be_sent():
    """A message in a queue holds about 48 KB."""
    text = "EVALUATE Exposure -- " + "long " * 40_000
    detail = finish(start(tool("Long", [step("cube", "DAX", text, "cube")])))
    assert detail["run"]["status"] == "SUCCEEDED", detail


def slow_steps_can_be_reused_and_runs_compared():
    text = {"label": None, "required": True}
    tool_id = tool("Repeat", [
        step("trades", "SQL", "SELECT TOP (1000) region, amount, NEWID() AS stamp FROM trade ORDER BY id", "sales"),
        step("exposure", "DAX", "EVALUATE FILTER(Exposure, Exposure[Region] <> 0)", "cube"),
        step("scaled", "SCRIPT", "eachRow('exposure') { emit(region: it.Region, exposure: it['Total Exposure'] * inputs.factor) }", after=("trades", "exposure")),
    ], [{"name": "factor", "type": "DECIMAL", "defaultValue": "1", **text}])
    call("POST", f"/tools/{tool_id}/versions/1/promotion", {"target": "SANDBOX"})

    def run(factor, reuse):
        run_id = call("POST", "/runs", {"toolId": tool_id, "version": 1, "inputs": {"factor": factor}, "reuse": reuse})["id"]
        detail = finish(run_id)
        assert detail["run"]["status"] == "SUCCEEDED", detail
        return run_id, [entry["stepId"] for entry in detail["steps"] if entry["reusedFrom"]]

    first, reused = run("1", False)
    assert reused == [], reused
    second, reused = run("2", True)
    assert reused == ["trades", "exposure"], reused
    assert rows(first, "trades")["rows"] == rows(second, "trades")["rows"]
    assert run("2", True)[1] == ["trades", "exposure", "scaled"]
    assert run("2", False)[1] == []

    changes = call("GET", f"/runs/{second}/steps/scaled/changes?since={first}&by=region&measure=exposure")
    assert changes["total"] == 3 and all(float(row[2]) == 2 * float(row[1]) for row in changes["rows"]), changes
    assert call("GET", f"/runs/{second}/steps/trades/changes?since={first}&by=region&measure=amount")["total"] == 0
    for form, starts in (("CSV", b"\xef\xbb\xbf"), ("XLSX", b"PK")):
        request = urllib.request.Request(f"{BASE}/runs/{second}/steps/trades/export?format={form}", headers={"X-Dev-Role": "ToolAdmin"})
        with urllib.request.urlopen(request, timeout=60) as response:
            assert response.read().startswith(starts), form


def main():
    wait_for_sources()
    checks = [all_step_types, failure_stops_later_steps, queries_are_read_only, data_sources_keep_to_themselves, scripts_are_isolated, cancelling_works,
              designed_tool_with_lists_and_notches, documents_are_made_from_results, a_version_can_be_cancelled, limits_are_judged_and_signed_off, steps_feed_later_queries, tools_are_reviewed_while_they_are_built, search_and_news_on_the_home_page,
              an_agent_can_change_a_tool, guides_ask_questions,
              slow_steps_can_be_reused_and_runs_compared, content_admins_write_only_content, readers_only_look,
              private_runs_are_for_their_owner, long_dax_queries_can_be_sent]
    # These take the whole of a data source, or stop the functions, so each of them waits until the others are done.
    alone = [[busy_data_sources_make_steps_wait], [a_run_survives_when_the_functions_stop]]
    failed = False
    for group in (checks, *alone):
        with ThreadPoolExecutor(len(group)) as pool:
            for check, future in [(c, pool.submit(c)) for c in group]:
                error = future.exception()
                failed |= error is not None
                print(f"{'FAIL' if error else 'ok  '} {check.__name__}{': ' + str(error)[:600] if error else ''}")
    sys.exit(failed)


if __name__ == "__main__":
    main()
