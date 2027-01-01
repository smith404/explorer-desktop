# Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
"""Uses the running application in a real browser: typing, clicking and keys. Any error in the browser's console is a failure."""
import json
import re
import sys
import time
import traceback
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

from client import call, step, wait_for_sources
from playwright.sync_api import expect, sync_playwright

SITE = "http://localhost:8080"
PICTURES = Path("../.cache/browser")
# What the browser itself writes to its console when a check does this on purpose.
ON_PURPOSE = {"two_people_change_one_tool": "status of 409", "two_people_write_one_page": "status of 409"}
# The pictures in the README.
SHOWN = Path("../docs/pictures")
PAGES = {"/tools": "Tools", "/runs": "Runs", "/help": "Help", "/lists": "Shared lists", "/data-sources": "Data sources", "/activity": "Activity",
         "/content": "Write content", "/transfer": "Import/export"}


def every_page_opens(page):
    page.goto(SITE)
    for path, name in PAGES.items():
        page.get_by_role("navigation", name="Main").get_by_role("link", name=name, exact=True).click()
        expect(page).to_have_url(SITE + path)
        expect(page.get_by_role("heading", level=1)).to_be_visible()
        page.wait_for_load_state("networkidle")
        page.screenshot(path=PICTURES / f"{path[1:]}.png")


def a_tool_is_found_and_run(page):
    page.goto(SITE)
    page.get_by_role("searchbox", name="Search").press_sequentially("largest exp", delay=20)
    page.get_by_role("link", name=re.compile("^Largest exposures Tool")).click()
    expect(page).to_have_url(re.compile("/tools/"))
    how_many = page.get_by_role("spinbutton", name="How many")
    how_many.fill("4")
    page.get_by_role("button", name="Find the largest").click()
    ranking = page.locator("[data-tour-id=widget-ranking]")
    expect(ranking.locator("tbody tr")).to_have_count(4, timeout=60_000)
    expect(page.locator("[data-tour-id=widget-chart] canvas, [data-tour-id=widget-chart] svg").first).to_be_visible()
    page.screenshot(path=PICTURES / "tool.png", full_page=True)


def new_tool():
    tool_id = call("POST", "/tools", {"name": f"Browser {time.time_ns()}", "description": "Browser check"})["id"]
    call("PUT", f"/tools/{tool_id}/versions/1", {"revision": 1, "definition": {
        "schemaVersion": 1, "retention": {"days": 1}, "inputs": [], "steps": [step("numbers", "SQL", "SELECT 1 AS a", "sales")]}})
    return tool_id


def labels(tool_id):
    return [field["label"] for field in call("GET", f"/tools/{tool_id}/versions/1")["definition"]["inputs"]]


def add_field(page, kind, label):
    page.locator("aside .item", has_text=kind).first.click()
    box = page.get_by_role("group", name="Settings of the selected item").get_by_label("Label", exact=True)
    box.fill(label)
    box.press("Tab")


def view(page, name):
    page.locator("mat-button-toggle button", has_text=name).click()


def a_field_is_added_in_the_workbench(page):
    tool_id = new_tool()
    page.goto(f"{SITE}/tools/{tool_id}/design/1")
    add_field(page, "Slider", "How many years")
    page.keyboard.press("Control+s")
    expect(page.get_by_text("Version 1, saved")).to_be_visible()
    expect(page.get_by_role("slider", name="How many years")).to_be_visible()
    page.screenshot(path=PICTURES / "workbench.png")
    assert labels(tool_id) == ["How many years"], labels(tool_id)


def a_tool_is_built_from_nothing(page):
    """Everything that docs/GUIDE.md tells a Tool Admin to do, with the mouse and the keyboard."""
    name = f"Browser {time.time_ns()}"
    page.goto(f"{SITE}/tools")
    page.get_by_role("button", name="New tool").click()
    page.get_by_role("textbox", name="Name", exact=True).fill(name)
    page.get_by_role("button", name="Create", exact=True).click()
    expect(page).to_have_url(re.compile("/design/"))

    view(page, "Steps")
    page.locator("[data-tour-id=add-step]").get_by_role("button", name="SQL query").click()
    page.get_by_role("combobox", name="Data source").click()
    page.get_by_role("option", name=re.compile("^sales$")).first.click()
    code = page.locator("app-code-box textarea")
    code.fill("SELECT country, SUM(exposure) AS exposure FROM holding GROUP BY country")
    code.press("Control+s")
    page.get_by_role("button", name="Grid", exact=True).click()

    view(page, "Page")
    add_field(page, "Dropdown, several choices", "Countries")
    page.get_by_role("group", name="Settings of the selected item").get_by_label("Choices from").select_option("Countries")
    page.get_by_role("tab", name="Data", exact=True).click()
    page.get_by_label("What should it do?").select_option(label="Keep rows that match the choices")
    page.get_by_label("Which column?").fill("country")
    page.get_by_role("button", name=re.compile("^Put it in")).click()
    expect(code).to_have_value(re.compile("{{ choices }}"))
    written = code.input_value()
    assert written.index("{% if choices %}") < written.index("{{ choices }}") < written.index("GROUP BY"), written
    # An undo takes back one change, and a redo brings it back.
    page.get_by_role("button", name="Undo", exact=True).first.click()
    expect(code).not_to_have_value(re.compile("choices"))
    page.get_by_role("button", name="Redo", exact=True).first.click()
    expect(code).to_have_value(re.compile("choices"))

    page.get_by_role("tab", name=re.compile("^Checks")).click()
    expect(page.locator("#tab-checks")).to_be_visible()
    page.keyboard.press("Control+Enter")
    grid = page.locator("app-step-result tbody tr")
    expect(grid.first).to_be_visible(timeout=60_000)
    assert grid.count() > 1
    view(page, "Try it")
    expect(page.locator("[data-tour-id=try-tool] tbody tr").first).to_be_visible(timeout=60_000)

    page.get_by_role("link", name="Versions and release").click()
    page.get_by_role("button", name="Move to test").click()
    expect(page.get_by_role("button", name="Move to production")).to_be_visible()


def two_people_change_one_tool(page):
    """One of them is in another window. Nobody's work may get lost without a question."""
    tool_id = new_tool()
    other = page.context.new_page()
    for window in (page, other):
        window.on("dialog", lambda dialog: dialog.accept())
        window.goto(f"{SITE}/tools/{tool_id}/design/1")
    add_field(other, "Slider", "From the other")
    other.keyboard.press("Control+s")
    expect(other.get_by_text("Version 1, saved")).to_be_visible()

    add_field(page, "Number", "Mine")
    page.keyboard.press("Control+s")
    notice = page.locator("app-save-conflict")
    expect(notice).to_contain_text("changed by someone else")
    page.screenshot(path=PICTURES / "conflict.png")
    with page.expect_download() as download:
        notice.get_by_role("button", name="Download mine").click()
    file = json.loads(Path(download.value.path()).read_text(encoding="utf-8"))
    found = call("POST", "/packages/check", file)[0]
    assert (found["action"], found["errors"], found["overwrites"]) == ("REPLACE_DRAFT", [], True), found
    assert labels(tool_id) == ["From the other"]
    notice.get_by_role("button", name="Replace theirs with mine").click()
    expect(page.get_by_text("Version 1, saved")).to_be_visible()
    expect(notice).to_have_count(0)
    assert labels(tool_id) == ["Mine"]

    add_field(other, "Slider", "Too late")
    other.keyboard.press("Control+s")
    other.locator("app-save-conflict").get_by_role("button", name="Load theirs").click()
    expect(other.get_by_text("Version 1, saved")).to_be_visible()
    expect(other.locator("app-canvas")).to_contain_text("Mine")
    expect(other.locator("app-canvas")).not_to_contain_text("From the other")
    assert labels(tool_id) == ["Mine"]


def quick_saves_are_no_conflict(page):
    tool_id = new_tool()
    page.goto(f"{SITE}/tools/{tool_id}/design/1")
    # A slow connection, so that the second save starts before the first one is done.
    page.route("**/versions/1", lambda route: (time.sleep(0.5), route.continue_()) if route.request.method == "PUT" else route.continue_())
    add_field(page, "Slider", "One")
    page.keyboard.press("Control+s")
    add_field(page, "Slider", "Two")
    page.keyboard.press("Control+s")
    page.keyboard.press("Control+s")
    expect(page.get_by_text("Version 1, saved")).to_be_visible(timeout=10_000)
    expect(page.locator("app-save-conflict")).to_have_count(0)
    assert labels(tool_id) == ["One", "Two"], labels(tool_id)


def a_list_is_typed_and_saved(page):
    page.goto(f"{SITE}/lists")
    page.get_by_role("button", name="New list").click()
    page.get_by_role("textbox", name="Name", exact=True).fill(f"Browser {time.time_ns()}")
    page.get_by_role("button", name="Create", exact=True).click()
    values = page.get_by_role("textbox", name="Values")
    values.fill("IT, Italy")
    values.press("Tab")
    expect(page.get_by_text("Not saved")).to_be_visible()
    page.get_by_role("button", name="Save", exact=True).click()
    expect(page.get_by_text("Not saved")).to_have_count(0)
    page.reload()
    expect(values).to_have_value("IT, Italy")


def the_keyboard_is_enough(page):
    """Opens, chooses, closes and sorts without the mouse, and always goes on from the same place."""
    page.goto(SITE)
    page.get_by_role("searchbox", name="Search").press_sequentially("rating stress", delay=20)
    page.get_by_role("link", name=re.compile("^Rating stress Tool")).press("Enter")
    countries = page.get_by_role("button", name=re.compile("^Countries:"))
    countries.press("Enter")
    expect(page.get_by_role("searchbox", name="Search Countries")).to_be_focused()
    page.keyboard.type("ital")
    # By its name, because on a slow computer the list still shows all countries for a moment.
    page.get_by_role("dialog", name="Countries").get_by_role("checkbox", name="Italy").press("Space")
    page.keyboard.press("Escape")
    expect(countries).to_be_focused()
    expect(countries).to_contain_text("Italy")
    day = page.get_by_role("button", name=re.compile("^Close of business"))
    day.press("Enter")
    expect(page.locator(".mat-calendar-body-active")).to_be_focused()
    page.keyboard.press("Enter")
    expect(page.locator("mat-calendar")).to_have_count(0)
    expect(day).to_be_focused()
    page.get_by_role("button", name="Run stress").press("Enter")
    page.get_by_role("tab", name="Rows").click(timeout=60_000)
    heading = page.locator("app-result-grid th button").first
    heading.press("Enter")
    expect(page.locator("app-result-grid th").first).to_have_attribute("aria-sort", "ascending", timeout=60_000)
    expect(heading).to_be_focused()


def two_people_write_one_page(page):
    title = f"Browser {time.time_ns()}"
    page_id = call("POST", "/content", {"kind": "LINK", "title": title})["id"]
    draft = call("GET", f"/content/{page_id}/draft")
    page.on("dialog", lambda dialog: dialog.accept())
    page.goto(f"{SITE}/content/{page_id}/edit")
    address = page.get_by_label("Web address")
    address.fill("https://example.com/mine")
    call("PUT", f"/content/{page_id}/draft", {"version": draft["version"], "revision": draft["revision"],
                                              "content": {**draft["content"], "url": "https://example.com/theirs"}})
    page.get_by_role("button", name="Save draft").click()
    expect(page.locator("app-save-conflict")).to_contain_text("changed by someone else")
    expect(address).to_have_value("https://example.com/mine")
    with page.expect_download() as download:
        page.get_by_role("button", name="Download mine").click()
    file = json.loads(Path(download.value.path()).read_text(encoding="utf-8"))
    found = call("POST", "/packages/check", file)[0]
    assert (found["action"], found["errors"], found["overwrites"]) == ("REPLACE_DRAFT", [], True), found
    page.get_by_role("button", name="Replace theirs with mine").click()
    expect(page.locator("app-save-conflict")).to_have_count(0)
    assert call("GET", f"/content/{page_id}/draft")["content"]["url"] == "https://example.com/mine"
    call("DELETE", f"/content/{page_id}")


def a_tour_is_made_and_taken(page):
    page_id = call("POST", "/content", {"kind": "TOUR", "title": f"Browser {time.time_ns()}"})["id"]
    page.goto(f"{SITE}/content/{page_id}/edit")
    page.get_by_role("button", name="Add stops on the screen").click()
    builder = page.get_by_role("region", name="Tour builder")
    parts = builder.get_by_role("combobox", name="Choose a part from a list")
    parts.focus()
    parts.select_option("nav-runs")
    builder.get_by_role("textbox", name="What to say").click()
    page.keyboard.type("Find your ")
    page.keyboard.press("Control+b")
    page.keyboard.type("runs")
    builder.get_by_label("Heading").fill("Runs")
    page.screenshot(path=PICTURES / "tour-builder.png")
    builder.get_by_role("button", name="Add stop").click()
    builder.get_by_role("button", name="Done").click()
    expect(page.locator("app-tour-editor .ProseMirror strong")).to_have_text("runs")
    page.screenshot(path=PICTURES / "tour-editor.png", full_page=True)
    page.get_by_role("button", name="Try it").click()
    expect(page.get_by_role("dialog", name="Runs").locator("strong")).to_have_text("runs")
    page.get_by_role("button", name="Finish").click()
    assert call("GET", f"/content/{page_id}/draft")["content"]["tour"]["stops"][0]["text"] == "<p>Find your <strong>runs</strong></p>"
    call("DELETE", f"/content/{page_id}")


def readers_see_only_help(page):
    page.goto(SITE)
    page.get_by_label("Roles to try").first.click()
    for box in page.get_by_role("group", name="Roles to try").get_by_role("checkbox").all():
        box.uncheck()
    page.get_by_role("checkbox", name="Reader", exact=True).check()
    page.get_by_role("button", name="Use these roles").click()
    main = page.get_by_role("navigation", name="Main")
    expect(main.get_by_role("link")).to_have_text(["Help"])


def workbench(page, name):
    """Opens the version of an example that is in development. Returns a way to put things back as they were."""
    tool_id = next(tool["id"] for tool in call("GET", "/tools") if tool["name"] == name)
    draft = next((v["version"] for v in call("GET", f"/tools/{tool_id}/versions") if v["stage"] == "DRAFT"), None)
    made = None if draft else call("POST", f"/tools/{tool_id}/versions", {"from": 1})["version"]
    page.goto(f"{SITE}/tools/{tool_id}/design/{draft or made}")
    return lambda: made and call("POST", f"/tools/{tool_id}/versions/{made}/cancellation")


def picture_of_a_tool(page):
    page.set_viewport_size({"width": 1440, "height": 1330})
    page.goto(SITE)
    page.get_by_role("searchbox", name="Search").press_sequentially("rating stress", delay=20)
    page.get_by_role("link", name=re.compile("^Rating stress Tool")).click()
    page.get_by_role("button", name=re.compile("^Countries")).click()
    for country in ("Italy", "Spain", "Japan"):
        page.get_by_role("option", name=country).or_(page.get_by_role("checkbox", name=country)).first.click()
    page.keyboard.press("Escape")
    for country, notches in {"Italy": 5, "Spain": 2, "Japan": 3}.items():
        for _ in range(notches):
            page.get_by_role("button", name=f"Lower Notches for {country}").click()
    page.get_by_role("button", name="Run stress").click()
    expect(page.locator("app-page-view canvas, app-page-view svg").first).to_be_visible(timeout=60_000)
    page.get_by_text("Succeeded").first.wait_for(timeout=60_000)
    page.wait_for_timeout(1500)
    page.screenshot(path=SHOWN / "tool.png")


def picture_of_the_page_view(page):
    undo = workbench(page, "Rating stress")
    try:
        page.locator("app-canvas app-widget").first.wait_for()
        page.wait_for_load_state("networkidle")
        page.wait_for_timeout(1500)
        page.screenshot(path=SHOWN / "workbench-page.png")
    finally:
        undo()


def picture_of_the_steps(page):
    undo = workbench(page, "Largest exposures")
    try:
        view(page, "Steps")
        page.wait_for_load_state("networkidle")
        page.wait_for_timeout(1500)
        page.screenshot(path=SHOWN / "workbench-steps.png")
    finally:
        undo()


def attempt(check):
    """Each check has a browser of its own. Returns what went wrong, if anything."""
    wrong = []
    meant = ON_PURPOSE.get(check.__name__)
    with sync_playwright() as playwright, playwright.chromium.launch() as browser:
        page = browser.new_context(viewport={"width": 1440, "height": 900}).new_page()
        page.on("console", lambda message: wrong.append(message.text) if message.type == "error" and not (meant and meant in message.text) else None)
        page.on("pageerror", lambda error: wrong.append(str(error)))
        try:
            check(page)
        except Exception:
            page.screenshot(path=PICTURES / f"failed-{check.__name__}.png")
            wrong.append(traceback.format_exc(limit=-3))
    return wrong


def main():
    PICTURES.mkdir(parents=True, exist_ok=True)
    wait_for_sources()
    SHOWN.mkdir(exist_ok=True)
    checks = [picture_of_a_tool, picture_of_the_page_view, picture_of_the_steps] if sys.argv[1:] == ["pictures"] else [
              every_page_opens, a_tool_is_found_and_run, a_field_is_added_in_the_workbench, a_tool_is_built_from_nothing, two_people_change_one_tool, two_people_write_one_page, the_keyboard_is_enough,
              quick_saves_are_no_conflict, a_list_is_typed_and_saved, a_tour_is_made_and_taken, readers_see_only_help]
    failed = False
    with ThreadPoolExecutor(4) as pool:
        for check, wrong in zip(checks, pool.map(attempt, checks)):
            failed |= bool(wrong)
            print(f"{'FAIL' if wrong else 'ok  '} {check.__name__}", *wrong, sep="\n     " if wrong else "")
    sys.exit(failed)


if __name__ == "__main__":
    main()
