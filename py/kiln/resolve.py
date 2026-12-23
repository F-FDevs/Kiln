# kiln/resolve.py
import os

from .ast import (
    AnchorNode, ArrayNode, Document, Entry, IncludeNode,
    ObjectNode, RefNode, StringNode,
)
from .errors import KilnParseError
from .parser import Parser


def resolve(doc: Document, base_dir: str = ".", *, env: bool = True) -> Document:
    doc = _expand_includes(doc, base_dir, frozenset())
    anchors: dict = {}
    _collect_anchors(doc.entries, anchors)
    _resolve_anchors(anchors)
    doc = _replace_refs_doc(doc, anchors)
    if env:
        doc = _expand_env_doc(doc)
    _check_duplicates(doc.entries, scope="document")
    return doc


# -- includes -------------------------------------------------------------

def _expand_includes(doc: Document, base_dir: str, seen: frozenset) -> Document:
    out = []
    for e in doc.entries:
        if isinstance(e.value, IncludeNode):
            path = os.path.join(base_dir, e.value.path)
            if not os.path.isfile(path):
                raise KilnParseError(e.line, e.col, f"include not found: {path}")
            real = os.path.realpath(path)
            if real in seen:
                raise KilnParseError(e.line, e.col,
                                     f"include cycle detected: {e.value.path}")
            with open(path, "r", encoding="utf-8") as f:
                src = f.read()
            sub = Parser(src).parse_document()
            sub = _expand_includes(
                sub, os.path.dirname(os.path.abspath(path)), seen | {real}
            )
            if e.comment and sub.entries:
                first = sub.entries[0]
                first.comment = (
                    e.comment if first.comment is None
                    else e.comment + "\n" + first.comment
                )
            elif e.comment:
                doc.comment = (
                    e.comment if doc.comment is None
                    else doc.comment + "\n" + e.comment
                )
            out.extend(sub.entries)
        else:
            _expand_includes_in_value(e.value, base_dir, seen)
            out.append(e)
    return Document(entries=out, comment=doc.comment)


def _expand_includes_in_value(v, base_dir: str, seen: frozenset):
    if isinstance(v, ObjectNode):
        sub = _expand_includes(Document(entries=v.entries), base_dir, seen)
        v.entries = sub.entries
    elif isinstance(v, ArrayNode):
        for item in v.items:
            _expand_includes_in_value(item, base_dir, seen)
    elif isinstance(v, AnchorNode):
        _expand_includes_in_value(v.value, base_dir, seen)


# -- anchors --------------------------------------------------------------

def _collect_anchors(entries, anchors: dict):
    for e in entries:
        _collect_anchors_value(e.value, anchors, e.line, e.col)


def _collect_anchors_value(v, anchors: dict, line: int, col: int):
    if isinstance(v, AnchorNode):
        if v.name in anchors:
            raise KilnParseError(v.line, v.col, f"duplicate anchor &{v.name}")
        anchors[v.name] = v.value
        _collect_anchors_value(v.value, anchors, line, col)
    elif isinstance(v, ObjectNode):
        _collect_anchors(v.entries, anchors)
    elif isinstance(v, ArrayNode):
        for item in v.items:
            _collect_anchors_value(item, anchors, line, col)


def _resolve_anchors(anchors: dict):
    """Resolve refs inside anchor values to a fixpoint so chains like
    `a : &x *y` / `b : &y 1` don't leak a RefNode into the tree."""
    for _ in range(len(anchors) + 1):
        changed = False
        for name, val in anchors.items():
            new_val = _replace_refs(val, anchors, 0, 0)
            if new_val is not val and not _same_shape(val, new_val):
                anchors[name] = new_val
                changed = True
        if not changed:
            return
    # A ref cycle among anchors is unreachable; if we get here it's a genuine loop.
    raise KilnParseError(0, 0, "anchor reference cycle")


def _same_shape(a, b) -> bool:
    return a is b


def _replace_refs_doc(doc: Document, anchors: dict) -> Document:
    for e in doc.entries:
        e.value = _replace_refs(e.value, anchors, e.line, e.col)
    return doc


def _replace_refs(v, anchors: dict, line: int, col: int):
    if isinstance(v, RefNode):
        if v.name not in anchors:
            raise KilnParseError(line, col, f"undefined anchor *{v.name}")
        return _deep_copy(anchors[v.name])
    if isinstance(v, AnchorNode):
        v.value = _replace_refs(v.value, anchors, line, col)
        return v
    if isinstance(v, ObjectNode):
        for e in v.entries:
            e.value = _replace_refs(e.value, anchors, e.line, e.col)
        return v
    if isinstance(v, ArrayNode):
        v.items = [_replace_refs(x, anchors, line, col) for x in v.items]
        return v
    return v


def _deep_copy(n):
    if isinstance(n, ObjectNode):
        return ObjectNode(
            entries=[Entry(key=e.key, key_style=e.key_style,
                           value=_deep_copy(e.value), comment=e.comment,
                           line=e.line, col=e.col)
                     for e in n.entries],
            line=n.line, col=n.col)
    if isinstance(n, ArrayNode):
        return ArrayNode(items=[_deep_copy(x) for x in n.items],
                         line=n.line, col=n.col)
    if isinstance(n, AnchorNode):
        return AnchorNode(name=n.name, value=_deep_copy(n.value),
                          line=n.line, col=n.col)
    if isinstance(n, StringNode):
        return StringNode(value=n.value, style=n.style,
                          line=n.line, col=n.col)
    if isinstance(n, RefNode):
        return RefNode(name=n.name, line=n.line, col=n.col)
    if isinstance(n, IncludeNode):
        return IncludeNode(path=n.path, line=n.line, col=n.col)
    # Int/Bool/Float/Null: immutable scalars, safe to share the node or copy
    try:
        return type(n)(value=n.value, line=n.line, col=n.col)
    except TypeError:
        return type(n)(line=n.line, col=n.col)


# -- duplicate keys after splice ------------------------------------------

def _check_duplicates(entries, scope: str):
    seen = {}
    for e in entries:
        if e.key == "":
            continue
        if e.key in seen:
            raise KilnParseError(e.line, e.col,
                                 f"duplicate key '{e.key}' in {scope}")
        seen[e.key] = e
        if isinstance(e.value, ObjectNode):
            _check_duplicates(e.value.entries, scope=f"block '{e.key}'")
        elif isinstance(e.value, AnchorNode) and isinstance(e.value.value, ObjectNode):
            _check_duplicates(e.value.value.entries, scope=f"block '{e.key}'")


# -- env vars -------------------------------------------------------------

def _expand_env_doc(doc: Document) -> Document:
    for e in doc.entries:
        e.value = _expand_env(e.value)
    return doc


def _expand_env(v):
    if isinstance(v, StringNode):
        if v.style == "`":
            return v
        v.value = _expand_env_str(v.value)
        return v
    if isinstance(v, ObjectNode):
        for e in v.entries:
            e.value = _expand_env(e.value)
        return v
    if isinstance(v, ArrayNode):
        v.items = [_expand_env(x) for x in v.items]
        return v
    if isinstance(v, AnchorNode):
        v.value = _expand_env(v.value)
        return v
    return v


def _expand_env_str(s: str) -> str:
    out = []
    i, n = 0, len(s)
    while i < n:
        c = s[i]
        if c == "$" and i + 1 < n and s[i + 1] == "$":
            out.append("$")
            i += 2
        elif c == "$" and i + 1 < n and s[i + 1] == "{":
            end = s.find("}", i + 2)
            if end == -1:
                out.append(s[i:])
                break
            out.append(os.environ.get(s[i + 2:end], ""))
            i = end + 1
        elif c == "$" and i + 1 < n and (s[i + 1].isalnum() or s[i + 1] == "_"):
            j = i + 1
            while j < n and (s[j].isalnum() or s[j] == "_"):
                j += 1
            out.append(os.environ.get(s[i + 1:j], ""))
            i = j
        else:
            out.append(c)
            i += 1
    return "".join(out)