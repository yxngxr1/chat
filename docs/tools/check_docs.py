"""Check relative Markdown links, section anchors and quarterly ticket references."""

import re
import sys
from pathlib import Path
from urllib.parse import unquote, urlsplit


ROOT = Path(__file__).resolve().parents[2]
DOCS = ROOT / "docs"
LINK = re.compile(r"\[[^\]\n]+\]\(([^)\n]+)\)")
HEADING = re.compile(r"^#{1,6}\s+(.+)$", re.MULTILINE)
TICKET = re.compile(r"\[([A-Z][A-Z0-9]*-\d+)\]\(([^)]+)\)")
TICKET_ID = re.compile(r"[A-Z][A-Z0-9]*-\d+")
FENCE = re.compile(r"^ {0,3}(`{3,}|~{3,}).*?^ {0,3}\1[ \t]*$", re.MULTILINE | re.DOTALL)


def section_ids(markdown):
    used = set()
    for heading in HEADING.findall(markdown):
        base = re.sub(r"[^\w -]", "", heading.lower()).replace(" ", "-")
        name = base
        count = 0
        while name in used:
            count += 1
            name = f"{base}-{count}"
        used.add(name)
    return used


def main():
    files = [ROOT / "README.md", ROOT / "AGENTS.md", ROOT / "PROJECT-PLAN.md"]
    files.extend(sorted(DOCS.rglob("*.md")))
    pages = {p: FENCE.sub("", p.read_text(encoding="utf-8")) for p in files}
    sections = {p: section_ids(body) for p, body in pages.items()}
    errors = []

    def report(page, message):
        errors.append(f"{page.relative_to(ROOT)}: {message}")

    for page, body in pages.items():
        for href in LINK.findall(body):
            url = urlsplit(href)
            if url.scheme or url.netloc:
                continue
            target = (page.parent / unquote(url.path)).resolve() if url.path else page
            if not target.exists():
                report(page, f"нет файла {href}")
            elif url.fragment and target in sections and unquote(url.fragment) not in sections[target]:
                report(page, f"нет раздела {href}")

    tickets = {}
    for page in sorted((DOCS / "backlog").glob("*/*.md")):
        key = page.stem
        if not TICKET_ID.fullmatch(key) or not pages[page].startswith(f"# {key} · "):
            report(page, "ID в имени файла и заголовке должен совпадать")
        if key in tickets:
            report(page, f"повтор ID {key}")
        tickets[key] = page

    index = ROOT / "PROJECT-PLAN.md"
    indexed = {(index.parent / href).resolve() for href in LINK.findall(pages[index])}
    plans = set((DOCS / "roadmap").glob("*.md"))
    current = [
        (index.parent / href).resolve()
        for row in pages[index].splitlines() if row.startswith("|") and "Текущий" in row
        for href in LINK.findall(row)
    ]
    if len(current) != 1 or current[0] not in plans:
        report(index, "укажите один текущий квартал со ссылкой на его план")
    owners = {}
    for plan in sorted(plans):
        if plan not in indexed:
            report(index, f"нет ссылки на {plan.name}")
        for row in pages[plan].splitlines():
            if not row.startswith("|"):
                continue
            first_cell = row.split("|", 2)[1].strip()
            match = TICKET.fullmatch(first_cell)
            if not match:
                if TICKET_ID.search(first_cell):
                    report(plan, f"нужна прямая ссылка на тикет {first_cell}")
                continue
            key, href = match.groups()
            if tickets.get(key) != (plan.parent / href).resolve():
                report(plan, f"ссылка {href} не ведёт к {key}")
            status = row.rstrip().rstrip("|").rsplit("|", 1)[-1].strip()
            if status.startswith("Перенесено"):
                continue
            if key in owners:
                report(plan, f"у {key} уже есть рабочая строка в {owners[key].name}")
            owners[key] = plan

    if errors:
        print("\n".join(errors), file=sys.stderr)
        return 1
    print(f"Проверено Markdown-страниц: {len(pages)}, тикетов: {len(tickets)}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
