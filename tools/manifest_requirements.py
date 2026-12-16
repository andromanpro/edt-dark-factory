"""Validate OSGi requirements and Eclipse command contributions."""

import re
import shlex


def validate_optimize_query(xml, entries):
    command = "com.codepilot1c.ui.commands.OptimizeQuery"
    handler = "com.codepilot1c.ui.handlers.OptimizeQueryHandler"
    menus = xml.findall("./extension[@point='org.eclipse.ui.menus']/menuContribution")
    locations = [menu.get("locationURI") for menu in menus
                 for item in menu.iter("command") if item.get("commandId") == command]
    expected = {"menu:org.eclipse.ui.main.menu?after=additions",
                "popup:#TextEditorContext?after=additions",
                "popup:org.eclipse.ui.popup.any?after=additions"}
    if len(locations) != len(expected) or set(locations) != expected:
        raise ValueError("Unexpected OptimizeQuery menu contributions")
    commands = xml.findall(f"./extension[@point='org.eclipse.ui.commands']/command[@id='{command}']")
    if len(commands) != 1 or commands[0].get("name") != "%command.optimizeQuery.name":
        raise ValueError("Missing or duplicate OptimizeQuery command")
    handlers = xml.findall(f"./extension[@point='org.eclipse.ui.handlers']/handler[@commandId='{command}']")
    if len(handlers) != 1 or handlers[0].get("class") != handler:
        raise ValueError("Invalid OptimizeQuery handler registration")
    if handler.replace(".", "/") + ".class" not in entries:
        raise ValueError("Missing OptimizeQuery handler class in UI bundle")


def validate_manifest_requirements(text):
    unfolded = text.replace("\r\n", "\n").replace("\n ", "")
    headers = {}
    for line in unfolded.splitlines():
        if not line:
            continue
        name, separator, value = line.partition(":")
        if not separator or not name:
            raise ValueError("Invalid bundle manifest header")
        key = name.casefold()
        if key in headers:
            raise ValueError("Duplicate bundle manifest header: " + name)
        headers[key] = value.strip()
    for name in ["import-package", "export-package", "require-bundle"]:
        value = re.sub(r"\s*(:?=)\s*", r"\1", headers.get(name, ""))
        lexer = shlex.shlex(value, posix=True, punctuation_chars=",;")
        lexer.whitespace_split = True
        lexer.commenters = ""
        components = set()
        attributes = False
        for token in lexer:
            if token == ",":
                attributes = False
            elif token == ";":
                continue
            elif "=" in token:
                attributes = True
            elif not attributes:
                if token in components:
                    raise ValueError("Duplicate " + name + " component: " + token)
                components.add(token)
