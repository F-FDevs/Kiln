# kiln/serialize.py
from .ast import (
    AnchorNode, ArrayNode, BoolNode, Document, FloatNode, IncludeNode,
    IntNode, NullNode, ObjectNode, RefNode, StringNode,
)

INLINE_THRESHOLD = 60


def serialize(doc: Document) -> str:
    out = []
    if doc.comment:
        out.append(f">> {doc.comment} <<")
    body = _emit_entries(doc.entries, indent=0)
    if body:
        out.append(body)
    return ("\n".join(out) + "\n") if out else ""


def _emit_entries(entries, indent: int) -> str:
    lines = []
    pad = "  " * indent
    key_len = max((len(_key_text(e)) for e in entries if e.key), default=0)
    for e in entries:
        lines.extend(_emit_entry(e, indent, pad, key_len))
    return "\n".join(lines)


def _key_text(e) -> str:
    if e.key_style == "bare":
        return e.key
    return '"' + e.key + '"'


def _emit_entry(e, indent: int, pad: str, key_len: int):
    if isinstance(e.value, IncludeNode):
        line = f'{pad}@include "{e.value.path}"'
        if e.comment:
            line += f"  >> {e.comment} <<"
        return [line]

    key = _key_text(e)

    if isinstance(e.value, AnchorNode) and isinstance(e.value.value, ObjectNode):
        out = []
        if e.comment:
            out.append(f"{pad}>> {e.comment} <<")
        out.append(f"{pad}{key} &{e.value.name} {{")
        body = _emit_entries(e.value.value.entries, indent + 1)
        if body:
            out.append(body)
        out.append(f"{pad}}}")
        return out

    if isinstance(e.value, ObjectNode) and not _can_inline(e.value):
        out = []
        if e.comment:
            out.append(f"{pad}>> {e.comment} <<")
        out.append(f"{pad}{key} {{")
        body = _emit_entries(e.value.entries, indent + 1)
        if body:
            out.append(body)
        out.append(f"{pad}}}")
        return out

    val = _emit_value(e.value, indent, inline_context=False)
    aligned = key.ljust(key_len)
    line = f"{pad}{aligned} : {val}"
    if e.comment:
        line += f"  >> {e.comment} <<"
    return [line]


def _can_inline(node) -> bool:
    return len(_emit_value(node, 0, inline_context=True)) <= INLINE_THRESHOLD


def _emit_value(v, indent: int, inline_context: bool = False) -> str:
    if isinstance(v, StringNode):
        return _emit_string(v)
    if isinstance(v, IntNode):
        return str(v.value)
    if isinstance(v, FloatNode):
        return repr(v.value)
    if isinstance(v, BoolNode):
        return "true" if v.value else "false"
    if isinstance(v, NullNode):
        return "null"
    if isinstance(v, AnchorNode):
        return "&" + v.name + " " + _emit_value(v.value, indent, inline_context)
    if isinstance(v, RefNode):
        return "*" + v.name
    if isinstance(v, IncludeNode):
        return f'@include "{v.path}"'
    if isinstance(v, ArrayNode):
        if inline_context or _can_inline(v):
            inner = ", ".join(_emit_value(x, indent, True) for x in v.items)
            return "[" + inner + "]"
        pad = "  " * (indent + 1)
        lines = [pad + _emit_value(x, indent + 1) for x in v.items]
        return "[\n" + "\n".join(lines) + "\n" + "  " * indent + "]"
    if isinstance(v, ObjectNode):
        if inline_context or _can_inline(v):
            inner = ", ".join(
                _key_text(e) + ": " + _emit_value(e.value, indent, True)
                for e in v.entries
            )
            return "{" + inner + "}"
        # non-inline nested object (e.g. inside an array): emit multi-line
        pad = "  " * (indent + 1)
        lines = []
        for e in v.entries:
            val = _emit_value(e.value, indent + 1, True)
            lines.append(pad + _key_text(e) + ": " + val)
        return "{\n" + "\n".join(lines) + "\n" + "  " * indent + "}"
    return "null"


def _emit_string(s: StringNode) -> str:
    if s.style == "bare" and _is_bare_ok(s.value):
        return s.value
    if s.style == "`":
        return "`" + s.value + "`"
    if s.style == '"""':
        return '"""' + _escape(s.value, quote='"') + '"""'
    if s.style == "'":
        return "'" + _escape(s.value, quote="'") + "'"
    return '"' + _escape(s.value, quote='"') + '"'


def _is_bare_ok(s: str) -> bool:
    if not s:
        return False
    if not (s[0].isalpha() or s[0] == "_"):
        return False
    return all(c.isalnum() or c in "_.-/" for c in s)


def _escape(s: str, quote: str) -> str:
    out = []
    for c in s:
        if c == "\n":
            out.append("\\n")
        elif c == "\t":
            out.append("\\t")
        elif c == "\r":
            out.append("\\r")
        elif c == "\b":
            out.append("\\b")
        elif c == "\f":
            out.append("\\f")
        elif c == "\\":
            out.append("\\\\")
        elif c == quote:
            out.append("\\" + quote)
        elif ord(c) < 0x20:
            out.append(f"\\u{{{ord(c):X}}}")
        else:
            out.append(c)
    return "".join(out)