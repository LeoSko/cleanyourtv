"""Bundle web/sky/src into the single web/sky/index.html that Lively Wallpaper loads (docs/live-sky.md).

The page is served behind a token query parameter, so it cannot load scripts or the star catalog by URL.
Each ES module becomes a function scope that returns its exports; its imports read the scopes of the
modules before it. launcher/sky/src/main/assets/stars.csv and moon.jpg go into bodies.js.
"""

import base64
import json
import re
from pathlib import Path

HERE = Path(__file__).resolve().parent
# Dependencies first.
SOURCES = [
    "ephemeris",
    "model",
    "planets",
    "twilight",
    "bodies",
    "rays",
    "shaders",
    "living",
    "frame",
    "rain",
    "glass",
    "rainglass",
    "weather",
    "main",
]
STARS = (
    HERE.parent.parent / "launcher" / "sky" / "src" / "main" / "assets" / "stars.csv"
)
IMPORT = re.compile(
    r"^import (\* as (\w+)|\{([^}]*)\}) from '\./(\w+)\.js';$", re.MULTILINE
)
EXPORT = re.compile(r"^export (?:async )?(?:const|function|class) (\w+)", re.MULTILINE)


def stars_literal() -> str:
    """The catalog rows as a JS string, after its header as comments (the catalog asks to be cited)."""
    lines = STARS.read_text(encoding="utf-8").splitlines()
    header = "".join(
        f"// {line[1:].strip()}\n" for line in lines if line.startswith("#")
    )
    rows = "\n".join(line for line in lines if line and not line.startswith("#"))
    return "\n" + header + json.dumps(rows)


def module(name: str) -> str:
    """One source file as a scope: `const m_<name> = (() => { ...; return {exports}; })();`."""
    code = (HERE / "src" / f"{name}.js").read_text(encoding="utf-8")
    code = code.replace("/*STARS*/''", stars_literal(), 1)
    moon = base64.b64encode((STARS.parent / "moon.jpg").read_bytes()).decode()
    code = code.replace("/*MOON*/''", f"'data:image/jpeg;base64,{moon}'", 1)

    def bind(m: re.Match) -> str:
        names = m.group(2) or "{" + m.group(3) + "}"
        return f"const {names} = m_{m.group(4)};"

    code = IMPORT.sub(bind, code)
    exports = EXPORT.findall(code)
    code = re.sub(r"^export ", "", code, flags=re.MULTILINE)
    return f"const m_{name} = (() => {{\n{code}\nreturn {{ {', '.join(exports)} }};\n}})();\n"


def main() -> None:
    scripts = "\n".join(module(name) for name in SOURCES)
    page = (HERE / "src" / "index.html").read_text(encoding="utf-8")
    (HERE / "index.html").write_text(
        page.replace("/*SCRIPTS*/", scripts.rstrip(), 1), encoding="utf-8"
    )


if __name__ == "__main__":
    main()
