#!/usr/bin/env python3
# Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
"""Adds the example tools, the shared lists they use and some content, unless they are already there."""
import json
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

from client import call, choices, raw, wait_for_sources, finish, start, step

LISTS = {
    "Regions": ("SELECT DISTINCT region FROM country ORDER BY region", "region", None, None, "sales"),
    "Countries": ("SELECT code, name, region FROM country ORDER BY region, name", "code", "name", "region", "sales"),
    "Industries": ("SELECT code, name FROM industry ORDER BY name", "code", "name", None, "sales"),
    "Business dates": ("SELECT DISTINCT cob_date FROM holding ORDER BY cob_date DESC", "cob_date", None, None, "sales"),
    "Rating scale": ("SELECT code FROM reference.rating_scale ORDER BY position", "code", None, None, "app_reference"),
}
HOLDINGS = """SELECT h.country, h.industry, h.rating, SUM(h.exposure) AS exposure,
    COALESCE(MAX(c.notch), 0) + COALESCE(MAX(i.notch), 0) AS notches
FROM holding h
LEFT JOIN {{ country_notches }} AS c(code, notch) ON c.code = h.country
LEFT JOIN {{ industry_notches }} AS i(code, notch) ON i.code = h.industry
WHERE h.cob_date = {{ cob_date }}
  {% if regions %} AND h.country IN (SELECT code FROM country WHERE region IN ({{ regions }})) {% endif %}
  {% if countries %} AND h.country IN ({{ countries }}) {% endif %}
  {% if industries %} AND h.industry IN ({{ industries }}) {% endif %}
GROUP BY h.country, h.industry, h.rating"""
STRESS = """def scale = rows('scale')*.value
def rate = rows('rates').collectEntries { [it.code, it.default_rate] }
def loss = (inputs.loss_severity as double) / 100
eachRow('holdings') { h ->
    // A negative notch is a downgrade, which moves down the scale. Nothing goes past either end.
    def place = scale.indexOf(h.rating) - h.notches
    def stressed = scale[Math.max(0, Math.min(scale.size() - 1, place as int))]
    def before = (h.exposure as double) * rate[h.rating] * loss
    def after = (h.exposure as double) * rate[stressed] * loss
    emit(country: h.country, industry: h.industry, rating: h.rating, stressed_rating: stressed, notches: h.notches,
         exposure: h.exposure, loss_before: before, loss_after: after, extra_loss: after - before)
}"""
BY_RATING = """def scale = rows('scale')*.value
def totals = [:].withDefault { [0G, 0G] }
eachRow('stress') {
    totals[it.rating][0] += it.exposure
    totals[it.stressed_rating][1] += it.exposure
}
scale.eachWithIndex { rating, i ->
    emit(position: String.format('%02d %s', i + 1, rating), before: totals[rating][0], after: totals[rating][1])
}"""


CONTENT = [
    ("GUIDE", "How to run a rating stress", "Choose a business date, notch the ratings and read the results", "downgrade scenario notching", """<h2>Before you start</h2>
<p>Decide which countries or industries you want to stress.</p>
<ol>
<li><p>Open <strong>Rating stress</strong> and check the close of business date.</p></li>
<li><p>Pick countries, industries or both. Picking none includes all of them.</p></li>
<li><p>Lower the notches. A minus is a downgrade.</p></li>
<li><p>Press <strong>Run stress</strong>. You can leave the page: the home page shows when the run has finished.</p></li>
</ol>
<div class="callout note">
<p>A notch moves a rating by one place on the rating scale.</p>
</div>"""),
    ("ARTICLE", "What expected loss means", "How the figures in the stress tools are worked out", "EL PD LGD exposure default", """<p>Expected loss is the average loss to plan for on a holding.</p>
<p><strong>Expected loss = exposure × default rate × loss if the borrower defaults</strong></p>
<p>A downgrade raises the default rate, so the expected loss rises even though the exposure stays the same.</p>"""),
    ("LINK", "DAX reference", "Microsoft's guide to every DAX function", "analysis services query language",
     "https://learn.microsoft.com/dax/"),
]


def stop(page, target, title, text):
    return {"page": page, "target": target, "title": title, "text": f"<p>{text}</p>"}


def tours(largest):
    """Tours of the application and of the "Largest exposures" tool, whose id is given."""
    tool, manage = f"/tools/{largest}", f"/tools/{largest}/manage"
    return [
        ("TOUR", "Find your way around", "A one-minute tour of the application", "welcome start introduction", {"automatic": True, "adminsOnly": False, "stops": [
            stop("/", "", "Welcome", "This short tour shows where things are. You can close it now and take it later from <strong>Show me around</strong>."),
            stop("/", "home-search", "Search for anything", "Type a word or two to find tools, guides, tours and other sites. News of your own runs appears below."),
            stop("/tools", "tool-list", "Tools", "Every tool you can run is listed here. Open one, make your choices and run it."),
            stop("/runs", "run-list", "Runs", "Long runs carry on after you leave the page. Come back here for their results."),
        ]}),
        ("TOUR", "Using Largest exposures", "What each part of the tool does", "ranking", {"automatic": True, "adminsOnly": False, "stops": [
            stop(tool, "widget-cob_date", "Choose a day", "The latest business date is already chosen."),
            stop(tool, "widget-breakdown", "Choose what to rank", "Compare industries, countries or ratings."),
            stop(tool, "widget-run", "Run it", "Press the button. You can use the page while this tour is open."),
            stop(tool, "widget-chart", "Read the result", "The largest come first. <strong>Show table</strong> lists the figures."),
            stop(tool, "widget-detail", "See what is behind it", "These are the holdings that make up each bar."),
        ]}),
        ("TOUR", "How a tool is made", "Follow a choice from the page to a query, a script and the next query", "admin build steps template workbench", {"automatic": False, "adminsOnly": True, "stops": [
            stop(f"{tool}/design/1", "design-data", "The workbench", "What people choose becomes the data on the left. The step in the middle uses it, and the query on the right is what is sent. Under <strong>Try it</strong>, change a choice and watch all three."),
            stop(f"{tool}/design/1", "step-flow", "Steps", "Input is on the left and output on the right. The first query adds up exposures, the script ranks them, and the second query finds the holdings. Select a step to see its text."),
            stop(manage, "tool-versions", "Versions and release", "Change a version in the workbench, move it to test, then to production. Users keep the version in production until then."),
            stop("/data-sources", "data-source-list", "Data sources", "Steps can read these. They are set up in the functions, not here."),
        ]}),
    ]


def ask(name, title, answers, then=None, rules=(), several=False, text=""):
    """A question. Each answer is its id, its text and where it leads, if that is not the same for all."""
    return {"id": name, "type": "QUESTION", "title": title, "text": text, "several": several, "next": then,
            "answers": [{"id": a, "label": label, "next": to} for a, label, to in answers],
            "rules": [{"when": [{"question": q, "answers": list(chosen), "match": match} for q, match, chosen in when], "next": to} for when, to in rules]}


def advise(name, title, text):
    return {"id": name, "type": "RESULT", "title": title, "text": text}


def questions(stress, largest):
    """Shows a question that follows from one answer, and advice that depends on several."""
    return ("QUESTIONS", "Which tool do I need?", "Answer a few questions to find the right tool", "choose start help recommend", [
        ask("aim", "What do you want to find out?", [("size", "Where our exposure is", "group"), ("loss", "What we could lose if ratings fall", "scope")]),
        ask("group", "How do you want to break it down?", [("one", "By industry, country or rating", None), ("raw", "I want the raw figures", "ask")], "largest"),
        ask("scope", "What should change?", [("country", "Countries", None), ("industry", "Industries", None), ("market", "Interest rates or prices", None)], "stress",
            [([("scope", "ANY", ["market"])], "ask"), ([("scope", "ALL", ["country", "industry"])], "both")], several=True, text="<p>Notches move a rating <strong>up or down</strong>.</p>"),
        advise("largest", "Use Largest exposures", f'<p>It ranks exposures and lists the holdings behind them.</p><p><a class="button" href="/tools/{largest}">Open Largest exposures</a></p>'),
        advise("stress", "Use Rating stress", f'<p>Choose the countries or industries, then set a notch for each.</p><p><a class="button" href="/tools/{stress}">Open Rating stress</a></p>'),
        advise("both", "Use Rating stress with both tables", f'<div class="callout note"><p>Notches add up. A bank in Italy gets the notches for Italy <em>and</em> for banks.</p></div><p><a class="button" href="/tools/{stress}">Open Rating stress</a></p>'),
        advise("ask", "There is no tool for this yet", "<p>Ask the risk team. They can build one.</p>"),
    ])


def write(kind, title, description, keywords, text):
    page = {"title": title, "description": description, "keywords": keywords, "body": text if kind in ("GUIDE", "ARTICLE") else "",
            "url": text if kind == "LINK" else "", "tour": text if kind == "TOUR" else None,
            "questions": {"steps": text} if kind == "QUESTIONS" else None}
    page_id = call("POST", "/content", {"kind": kind, "title": title})["id"]
    saved = call("PUT", f"/content/{page_id}/draft", {"version": 1, "revision": 1, "content": page})
    call("POST", f"/content/{page_id}/publication", {"version": saved["version"], "revision": saved["revision"]})
    return page_id


def field(name, label, kind, **rest):
    return {"name": name, "label": label, "help": None, "type": kind, "required": False, "multiple": False, "defaultValue": None,
            "initial": None, "min": None, "max": None, "list": None, "parent": None, "columns": [], **rest}


def notches(name, label, parent):
    return field(name, label, "TABLE", parent=parent, help="A minus is a downgrade", columns=[
        {"name": "notch", "label": "Notches", "type": "INTEGER", "defaultValue": "0", "min": -16, "max": 16}])


def item(name, kind, box, parent=None, tab=0, **rest):
    x, y, w, h = box
    return {"id": name, "type": kind, "parent": parent, "tab": tab, "x": x, "y": y, "w": w, "h": h,
            "title": None, "input": None, "step": None, "options": {}, **rest}


def page():
    figure = {"calculation": "SUM", "decimals": 0}
    return {"widgets": [
        item("scenario", "PANEL", (0, 0, 12, 10), title="Scenario"),
        *[item(name, "INPUT", (i * 3, 0, 3, 2), "scenario", input=name)
          for i, name in enumerate(("cob_date", "regions", "countries", "industries"))],
        item("country_table", "INPUT", (0, 2, 4, 6), "scenario", input="country_notches"),
        item("industry_table", "INPUT", (4, 2, 4, 6), "scenario", input="industry_notches"),
        item("severity", "INPUT", (8, 2, 4, 2), "scenario", input="loss_severity", options={"display": "slider"}),
        item("run", "RUN", (8, 4, 4, 2), "scenario", title="Run stress"),
        item("total", "FIGURE", (0, 10, 4, 3), step="stress", title="Exposure", options={**figure, "column": "exposure"}),
        item("before", "FIGURE", (4, 10, 4, 3), step="stress", title="Expected loss before", options={**figure, "column": "loss_before"}),
        item("after", "FIGURE", (8, 10, 4, 3), step="stress", title="Expected loss after", options={**figure, "column": "loss_after"}),
        item("results", "TABS", (0, 13, 12, 12), options={"tabs": ["Charts", "Rows"]}),
        item("ratings", "CHART", (0, 0, 7, 10), "results", step="by_rating", title="Exposure by rating, before and after",
             options={"kind": "bar", "x": "position", "y": ["before", "after"], "calculation": "SUM"}),
        item("countries_chart", "CHART", (7, 0, 5, 10), "results", step="stress", title="Extra loss by country",
             options={"kind": "bar", "x": "country", "y": ["extra_loss"], "calculation": "SUM", "order": "largest", "horizontal": True, "click": "filter"}),
        item("rows", "GRID", (0, 0, 12, 10), "results", 1, step="stress", title="Every holding"),
    ]}


def definition(suffix=""):
    text = {name: name + suffix for name in LISTS}
    many = {"multiple": True}
    return {"schemaVersion": 1, "retention": {"days": 366}, "page": page(), "inputs": [
        field("cob_date", "Close of business", "DATE", required=True, list=text["Business dates"], initial="LATEST"),
        field("regions", "Regions", "TEXT", list=text["Regions"], help="None means all", **many),
        field("countries", "Countries", "TEXT", list=text["Countries"], parent="regions", help="None means all", **many),
        field("industries", "Industries", "TEXT", list=text["Industries"], help="None means all", **many),
        notches("country_notches", "Notches by country", "countries"),
        notches("industry_notches", "Notches by industry", "industries"),
        field("loss_severity", "Loss if a borrower defaults, %", "INTEGER", required=True, defaultValue="45", min=0, max=100),
    ], "steps": [
        step("holdings", "SQL", HOLDINGS, "sales"),
        step("rates", "SQL", "SELECT code, default_rate FROM rating", "sales"),
        step("scale", "LIST", text["Rating scale"]),
        step("stress", "SCRIPT", STRESS, after=("holdings", "rates", "scale")),
        step("by_rating", "SCRIPT", BY_RATING, after=("stress", "scale")),
    ]}


TOTALS = """SELECT {{ breakdown | column }} AS code, SUM(exposure) AS exposure
FROM holding
WHERE cob_date = {{ cob_date }}
{% if countries %}  AND country IN ({{ countries }})
{% endif %}GROUP BY {{ breakdown | column }}"""
LARGEST = """def all = rows('totals').sort { -it.exposure }
def total = all.sum { it.exposure } ?: 1G
all.take(inputs.how_many as int).eachWithIndex { row, i ->
    emit(place: i + 1, code: row.code, exposure: row.exposure, share: (100 * row.exposure / total).round(1))
}"""
DETAIL = """SELECT l.place, l.code, h.id, h.country, h.industry, h.rating, h.exposure
FROM {{ largest }} AS l
JOIN holding h ON h.{{ breakdown | column }} = l.code
WHERE h.cob_date = {{ cob_date }}
{% if countries %}  AND h.country IN ({{ countries }})
{% endif %}ORDER BY l.place, h.exposure DESC"""


def largest_definition(suffix=""):
    """A query whose grouping is chosen by the user, a script that ranks the result, and a query that uses the ranking."""
    return {"schemaVersion": 1, "retention": {"days": 366}, "inputs": [
        field("cob_date", "Close of business", "DATE", required=True, list="Business dates" + suffix, initial="LATEST"),
        field("breakdown", "Break down by", "TEXT", required=True, list="Breakdowns" + suffix, initial="FIRST"),
        field("countries", "Countries", "TEXT", list="Countries" + suffix, help="None means all", multiple=True),
        field("how_many", "How many to show", "INTEGER", required=True, defaultValue="5", min=1, max=50),
    ], "steps": [
        step("totals", "SQL", TOTALS, "sales"),
        step("largest", "SCRIPT", LARGEST, after=("totals",)),
        step("holdings", "SQL", DETAIL, "sales", after=("largest",)),
    ], "page": {"widgets": [
        *[item(name, "INPUT", (i * 3, 0, 3, 2), input=name) for i, name in enumerate(("cob_date", "breakdown", "countries", "how_many"))],
        item("run", "RUN", (0, 2, 12, 2), title="Find the largest"),
        item("chart", "CHART", (0, 4, 7, 9), step="largest", title="Largest exposures",
             options={"kind": "bar", "x": "code", "y": ["exposure"], "calculation": "SUM", "order": "largest", "horizontal": True, "click": "filter"}),
        item("ranking", "GRID", (7, 4, 5, 9), step="largest", title="Share of the total, %"),
        item("detail", "GRID", (0, 13, 12, 10), step="holdings", title="Holdings behind them"),
    ]}}


def build_largest(suffix=""):
    """Needs the lists that build() makes. Returns the tool's id and test run."""
    list_id = create("LIST", "Breakdowns" + suffix, "Columns that exposures can be grouped by", {
        "schemaVersion": 1, "inputs": [], "steps": [], "list": {"items": [
            {"value": "industry", "label": "Industry", "group": None}, {"value": "country", "label": "Country", "group": None},
            {"value": "rating", "label": "Rating", "group": None}], "valueColumn": None, "labelColumn": None, "groupColumn": None, "refreshHours": None}})
    go_live(list_id)
    tool_id = create("TOOL", "Largest exposures" + suffix, "Rank exposures by industry, country or rating, and see the holdings behind the largest",
                     largest_definition(suffix))
    run_id = start(tool_id, {"cob_date": choices("Business dates" + suffix, "SANDBOX")[0], "breakdown": "country", "how_many": "3"})
    detail = finish(run_id)
    assert detail["run"]["status"] == "SUCCEEDED", detail
    go_live(tool_id)
    return tool_id, run_id


WHERE = """FROM holding
WHERE cob_date = {{ cob_date }}
{% if countries %}  AND country IN ({{ countries }})
{% endif %}"""


def block(kind, text=None, **rest):
    return {"type": kind, "text": text, "step": None, "columns": [], "figures": [], "chart": None, **rest}


REPORT = {"paper": "A4", "landscape": False, "header": None, "footer": "Made from data of {{ cob_date }}", "blocks": [
    block("HEADING", "Exposure report"),
    block("TEXT", "Close of business {{ cob_date | format: 'd MMMM yyyy' }}{% if countries %}, for {{ countries }} only{% endif %}."),
    block("FIGURES", figures=[
        {"label": "Total exposure", "text": "{{ by_industry.exposure | sum | format: '#,##0' }}"},
        {"label": "Holdings", "text": "{{ by_industry.holdings | sum }}"}, {"label": "Industries", "text": "{{ by_industry.size }}"}]),
    block("CHART", "Exposure by industry", step="by_industry", chart={"kind": "BAR", "x": "industry", "y": ["exposure"], "horizontal": True}),
    block("TABLE", "By industry", step="by_industry", columns=[
        {"name": "industry", "label": "Industry", "format": None, "total": False}, {"name": "holdings", "label": "Holdings", "format": "#,##0", "total": True},
        {"name": "exposure", "label": "Exposure", "format": "#,##0", "total": True}]),
    block("TABLE", "Largest holdings", step="largest", columns=[
        {"name": "country", "label": "Country", "format": None, "total": False}, {"name": "industry", "label": "Industry", "format": None, "total": False},
        {"name": "rating", "label": "Rating", "format": None, "total": False}, {"name": "exposure", "label": "Exposure", "format": "#,##0", "total": False}]),
]}


def document(name, ending, title, after):
    """A step that makes a document from one of the files in local/templates."""
    path = Path(__file__).parent / "templates" / f"exposure-report.{ending}"
    added = json.loads(raw("POST", "/templates", path.read_bytes())[0])
    assert set(after) <= set(added["names"]), added
    return {**step(name, "DOCUMENT", title, after=after), "template": {"id": added["id"], "name": path.name}}


def build_report(suffix=""):
    """Two queries, and a Word, an Excel and a PDF document made from their results. Needs the lists that build() makes. Returns the tool's id and test run."""
    results = ("by_industry", "largest")
    tool_id = create("TOOL", "Exposure report" + suffix, "Download exposure by industry and the largest holdings as a Word, Excel or PDF document", {"schemaVersion": 1, "retention": {"days": 366}, "inputs": [
        field("cob_date", "Close of business", "DATE", required=True, list="Business dates" + suffix, initial="LATEST"),
        field("countries", "Countries", "TEXT", list="Countries" + suffix, help="None means all", multiple=True),
    ], "steps": [
        step("by_industry", "SQL", f"SELECT industry, COUNT(*) AS holdings, SUM(exposure) AS exposure\n{WHERE}GROUP BY industry\nORDER BY exposure DESC", "sales"),
        step("largest", "SQL", f"SELECT TOP (20) country, industry, rating, exposure\n{WHERE}ORDER BY exposure DESC", "sales"),
        document("word", "docx", "Exposure report {{ cob_date | format: 'yyyy-MM-dd' }}", results),
        document("excel", "xlsx", "Exposure report {{ cob_date | format: 'yyyy-MM-dd' }}", results),
        {**step("pdf", "DOCUMENT", "Exposure report {{ cob_date | format: 'yyyy-MM-dd' }}", after=results), "layout": REPORT},
    ], "page": {"widgets": [
        item("cob_date", "INPUT", (0, 0, 3, 2), input="cob_date"), item("countries", "INPUT", (3, 0, 5, 2), input="countries"),
        item("run", "RUN", (0, 2, 12, 2), title="Make the report"),
        item("word", "DOWNLOAD", (0, 4, 4, 2), step="word", title="Download for Word"), item("excel", "DOWNLOAD", (4, 4, 4, 2), step="excel", title="Download for Excel"),
        item("pdf", "DOWNLOAD", (8, 4, 4, 2), step="pdf", title="Download PDF"),
        item("chart", "CHART", (0, 6, 7, 9), step="by_industry", title="Exposure by industry",
             options={"kind": "bar", "x": "industry", "y": ["exposure"], "calculation": "SUM", "order": "largest", "horizontal": True}),
        item("rows", "GRID", (7, 6, 5, 9), step="largest", title="Largest holdings"),
    ]}})
    run_id = start(tool_id, {"cob_date": choices("Business dates" + suffix, "SANDBOX")[0]})
    detail = finish(run_id)
    assert detail["run"]["status"] == "SUCCEEDED", detail
    go_live(tool_id)
    return tool_id, run_id


def create(kind, name, description, content):
    item_id = call("POST", "/tools", {"kind": kind, "name": name, "description": description})["id"]
    saved = call("PUT", f"/tools/{item_id}/versions/1", {"revision": 1, "definition": content})
    assert not saved["problems"], saved
    call("POST", f"/tools/{item_id}/versions/1/promotion", {"target": "SANDBOX"})
    return item_id


def go_live(item_id):
    call("POST", f"/tools/{item_id}/versions/1/promotion", {"target": "LIVE"})


def create_list(name, suffix):
    code, value, label, group, source = LISTS[name]
    item_id = create("LIST", name + suffix, "Example list", {
        "schemaVersion": 1, "inputs": [], "steps": [step("load", "SQL", code, source)],
        "list": {"items": [], "valueColumn": value, "labelColumn": label, "groupColumn": group, "refreshHours": 24}})
    choices(name + suffix, "SANDBOX")
    go_live(item_id)
    choices(name + suffix, "LIVE")


def stress_inputs(environment, suffix=""):
    return {"cob_date": choices("Business dates" + suffix, environment)[0], "countries": ["IT", "ES"], "industries": ["BANK"],
            "country_notches": [{"key": "IT", "notch": -3}, {"key": "ES", "notch": -2}], "industry_notches": [{"key": "BANK", "notch": -1}]}


def build(suffix=""):
    """Creates the lists and the tool, tests the tool in the sandbox and makes it live. Returns its id and test run."""
    with ThreadPoolExecutor(len(LISTS)) as pool:
        list(pool.map(lambda name: create_list(name, suffix), LISTS))
    tool_id = create("TOOL", "Rating stress" + suffix, "Notch ratings down or up for countries and industries, and see the effect on expected loss",
                     definition(suffix))
    run_id = start(tool_id, stress_inputs("SANDBOX", suffix))
    detail = finish(run_id)
    assert detail["run"]["status"] == "SUCCEEDED", detail
    go_live(tool_id)
    return tool_id, run_id


if __name__ == "__main__":
    written = {entry["name"] for entry in call("GET", "/content")}
    for entry in CONTENT:
        if entry[1] not in written:
            write(*entry)
    tools = {tool["name"] for tool in call("GET", "/tools")}
    for name, make in (("Rating stress", build), ("Largest exposures", build_largest), ("Exposure report", build_report)):
        if name not in tools:
            wait_for_sources()
            make()
            print(f"Added the {name} example")
    ids = {tool["name"]: tool["id"] for tool in call("GET", "/tools")}
    for entry in [*tours(ids["Largest exposures"]), questions(ids["Rating stress"], ids["Largest exposures"])]:
        if entry[1] not in written:
            write(*entry)
