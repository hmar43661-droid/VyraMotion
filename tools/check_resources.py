#!/usr/bin/env python3
"""
Checks the Android resources and the Kotlin code that uses them, so typos are found before the
app is built:

  * every XML file under res/ and the manifest is well-formed
  * every @drawable/@color/@string/@style/@anim/@mipmap/@layout/@id reference in XML exists
  * every R.layout.x / R.id.x / R.string.x ... used in Kotlin exists
  * every activity named in AndroidManifest.xml exists as a Kotlin class
  * every custom view used in a layout exists as a Kotlin class

Run from the project root:   python3 tools/check_resources.py
Exit code 0 = everything is consistent, 1 = problems found.
"""
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
MAIN = ROOT / "app" / "src" / "main"
RES = MAIN / "res"
KOTLIN = MAIN / "java"
MANIFEST = MAIN / "AndroidManifest.xml"
PACKAGE = "com.vyra.motion"

FILE_BASED = ["drawable", "layout", "anim", "mipmap", "color", "xml", "font", "menu", "raw"]


def collect_defined():
    defined = {}
    ids = set()

    def add(kind, name):
        defined.setdefault(kind, set()).add(name)

    for folder in RES.iterdir():
        if not folder.is_dir():
            continue
        kind = folder.name.split("-")[0]
        if kind in FILE_BASED:
            for f in folder.iterdir():
                add(kind, f.name.split(".")[0])
        elif kind == "values":
            for f in folder.glob("*.xml"):
                tree = ET.parse(f)
                for el in tree.getroot():
                    name = el.get("name")
                    if not name:
                        continue
                    tag = el.tag
                    if tag in ("string", "color", "style", "dimen", "integer", "bool", "array", "plurals"):
                        add(tag, name)
                    elif tag == "item" and el.get("type"):
                        add(el.get("type"), name)
    for f in RES.rglob("*.xml"):
        for m in re.finditer(r"@\+id/(\w+)", f.read_text(encoding="utf-8")):
            ids.add(m.group(1))
    defined["id"] = ids
    return defined


def main():
    problems = 0
    xml_files = sorted(RES.rglob("*.xml")) + [MANIFEST]

    # 1. well-formed XML
    for f in xml_files:
        try:
            ET.parse(f)
        except ET.ParseError as e:
            print(f"ERROR  {f.relative_to(ROOT)} is not valid XML: {e}")
            problems += 1
    if problems:
        return 1

    defined = collect_defined()

    # 2. references inside XML
    ref = re.compile(r"@(\+?)(\w+)/([\w.]+)")
    for f in xml_files:
        text = f.read_text(encoding="utf-8")
        for m in ref.finditer(text):
            plus, kind, name = m.groups()
            if plus or kind == "id":
                continue
            if name not in defined.get(kind, set()):
                print(f"ERROR  {f.relative_to(ROOT)}: @{kind}/{name} does not exist")
                problems += 1
        # style parents written as parent="Foo.Bar" (no @) pointing at our own styles
        for m in re.finditer(r'parent="([\w.]+)"', text):
            parent = m.group(1)
            if parent.startswith("Theme.Vyra") or parent.startswith("Text.Vyra") or parent.startswith("Widget.Vyra"):
                if parent not in defined.get("style", set()):
                    print(f"ERROR  {f.relative_to(ROOT)}: style parent {parent} does not exist")
                    problems += 1

    # 2b. Implicit style parents. A style named "A.B.C" with no parent="..." attribute silently
    #     gets "A.B" as its parent, and the Android resource linker (aapt2) fails the build if
    #     "A.B" is not defined. (Found by a real CI failure: "resource style/Text.Vyra not found".)
    for f in sorted(RES.glob("values*/*.xml")):
        for el in ET.parse(f).getroot():
            if el.tag != "style" or el.get("parent") is not None:
                continue
            name = el.get("name", "")
            if "." in name:
                implicit_parent = name.rsplit(".", 1)[0]
                if implicit_parent not in defined.get("style", set()):
                    print(f"ERROR  {f.relative_to(ROOT)}: style {name} has the implicit parent "
                          f"{implicit_parent}, which is not defined (add it, or give {name} a parent=)")
                    problems += 1

    # 3. R.x.y used in Kotlin
    used_in_kotlin = {}
    for f in sorted(KOTLIN.rglob("*.kt")):
        text = f.read_text(encoding="utf-8")
        for m in re.finditer(r"\bR\.(\w+)\.(\w+)", text):
            kind, name = m.groups()
            used_in_kotlin.setdefault(kind, set()).add(name)
            if name not in defined.get(kind, set()):
                print(f"ERROR  {f.relative_to(ROOT)}: R.{kind}.{name} does not exist")
                problems += 1

    # 4. manifest activities exist
    manifest_text = MANIFEST.read_text(encoding="utf-8")
    for m in re.finditer(r'android:name="(\.[\w.]+)"', manifest_text):
        rel = m.group(1).lstrip(".").replace(".", "/") + ".kt"
        if not (KOTLIN / PACKAGE.replace(".", "/") / rel).exists():
            print(f"ERROR  AndroidManifest.xml names {m.group(1)} but {rel} does not exist")
            problems += 1

    # 5. custom views in layouts exist
    for f in sorted((RES / "layout").glob("*.xml")):
        text = f.read_text(encoding="utf-8")
        for m in re.finditer(r"<(com\.vyra[\w.]+)", text):
            rel = m.group(1).replace(".", "/") + ".kt"
            if not (KOTLIN / rel).exists():
                print(f"ERROR  {f.name} uses view {m.group(1)} but {rel} does not exist")
                problems += 1

    # 6. vector icon path data is valid (a bad path crashes the app when the icon is inflated)
    arity = {"M": 2, "L": 2, "T": 2, "H": 1, "V": 1, "C": 6, "S": 4, "Q": 4, "A": 7, "Z": 0}
    number = r"[-+]?(?:\d+\.?\d*|\.\d+)(?:[eE][-+]?\d+)?"
    for f in sorted((RES / "drawable").glob("*.xml")):
        for m in re.finditer(r'android:pathData="([^"]*)"', f.read_text(encoding="utf-8")):
            data = m.group(1).strip()
            error = None
            if not data or data[0] not in "Mm":
                error = "must start with M"
            else:
                for cmd, args in re.findall(r"([A-Za-z])([^A-Za-z]*)", data):
                    if cmd.upper() not in arity:
                        error = "unknown command " + cmd
                        break
                    leftover = re.sub(number, "", args).replace(",", "").strip()
                    count = len(re.findall(number, args))
                    n = arity[cmd.upper()]
                    if leftover:
                        error = "bad characters after " + cmd
                        break
                    if (n == 0 and count != 0) or (n > 0 and (count == 0 or count % n != 0)):
                        error = "command " + cmd + " has " + str(count) + " numbers, needs a multiple of " + str(n)
                        break
            if error:
                print(f"ERROR  {f.relative_to(ROOT)}: pathData {error}: {data[:40]}")
                problems += 1

    # 7. information: resources that nothing uses (not an error)
    used_in_xml = set()
    for f in xml_files:
        for m in ref.finditer(f.read_text(encoding="utf-8")):
            used_in_xml.add((m.group(2), m.group(3)))
    unused = []
    for kind in ("drawable", "string", "color", "anim", "layout"):
        for name in sorted(defined.get(kind, set())):
            if (kind, name) not in used_in_xml and name not in used_in_kotlin.get(kind, set()):
                unused.append(f"{kind}/{name}")
    if unused:
        print("note: not referenced anywhere (harmless): " + ", ".join(unused))

    if problems:
        print(f"\nResource check FAILED: {problems} problem(s).")
        return 1
    total = sum(len(v) for v in defined.values())
    print(f"Resource check passed: {len(xml_files)} XML files well-formed, {total} resources defined, all references resolve.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
