# yasl/__init__.py
import os

from .ast import (
    AnchorNode, ArrayNode, BoolNode, Document, Entry, FloatNode,
    IncludeNode, IntNode, NullNode, ObjectNode, RefNode, StringNode,
)
from .errors import KilnParseError
from .parser import Parser
from .resolve import resolve
from .serialize import serialize

__all__ = [
    "loads", "dumps", "load_file", "dump_file", "to_dict", "Config",
    "KilnParseError", "Document", "Entry",
    "StringNode", "IntNode", "FloatNode", "BoolNode", "NullNode",
    "AnchorNode", "RefNode", "IncludeNode", "ArrayNode", "ObjectNode",
]


class Config(dict):
    """A dict that also supports dotted-path lookup:
        cfg["server.host"]  ==  cfg["server"]["host"]
    Still a normal dict for everything else (iteration, .get, json.dumps, ...).
    """

    def __getitem__(self, key):
        if isinstance(key, str) and "." in key and key not in self:
            cur = self
            for part in key.split("."):
                if not isinstance(cur, dict) or part not in cur:
                    raise KeyError(key)
                cur = cur[part]
            return cur
        return super().__getitem__(key)

    def get(self, key, default=None):
        try:
            return self[key]
        except KeyError:
            return default


def to_dict(node):
    if isinstance(node, Document):
        return Config((e.key, to_dict(e.value)) for e in node.entries if e.key)
    if isinstance(node, ObjectNode):
        return Config((e.key, to_dict(e.value)) for e in node.entries)
    if isinstance(node, ArrayNode):
        return [to_dict(x) for x in node.items]
    if isinstance(node, StringNode):
        return node.value
    if isinstance(node, (IntNode, FloatNode, BoolNode)):
        return node.value
    if isinstance(node, NullNode):
        return None
    if isinstance(node, AnchorNode):
        return to_dict(node.value)
    if isinstance(node, RefNode):
        raise KilnParseError(node.line, node.col,
                             f"unresolved reference *{node.name}")
    if isinstance(node, IncludeNode):
        return None
    return None


def loads(src: str, base_dir: str = ".", *, as_dict: bool = False, env: bool = True):
    doc = Parser(src).parse_document()
    doc = resolve(doc, base_dir, env=env)
    return to_dict(doc) if as_dict else doc


def dumps(doc) -> str:
    return serialize(doc)


def load_file(path: str = None, *, as_dict: bool = True, env: bool = True):
    """Load a .kl file. With no path, looks for config.kl in the CWD.
    If given a directory, looks for config.kl inside it."""
    if path is None:
        path = "config.kl"
    elif os.path.isdir(path):
        path = os.path.join(path, "config.kl")
    with open(path, "r", encoding="utf-8") as f:
        src = f.read()
    base_dir = os.path.dirname(os.path.abspath(path)) or "."
    return loads(src, base_dir=base_dir, as_dict=as_dict, env=env)


def dump_file(doc, path: str):
    with open(path, "w", encoding="utf-8") as f:
        f.write(dumps(doc))