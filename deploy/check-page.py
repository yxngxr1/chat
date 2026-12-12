"""Check the Angular entry point served through the public Ingress."""

from html.parser import HTMLParser
from pathlib import Path
import sys


class AngularPage(HTMLParser):
    has_root = False
    has_runtime_config = False

    def handle_starttag(self, tag, attrs):
        if tag == "app-root":
            self.has_root = True
        if tag == "script" and dict(attrs).get("src") == "/runtime-config.js":
            self.has_runtime_config = True


page = AngularPage()
page.feed(Path(sys.argv[1]).read_text(encoding="utf-8"))
if not (page.has_root and page.has_runtime_config):
    sys.exit("Angular root or runtime configuration script missing")
