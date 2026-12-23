# kiln/parser.py
from .ast import (
    AnchorNode, ArrayNode, BoolNode, Document, Entry, FloatNode,
    IncludeNode, IntNode, NullNode, ObjectNode, RefNode, StringNode,
)
from .errors import KilnParseError
from .lexer import Lexer


class Parser:
    def __init__(self, src: str):
        self.tokens = Lexer(src).tokens()
        self.i = 0

    def _peek(self, n: int = 0):
        j = self.i + n
        return self.tokens[j] if j < len(self.tokens) else self.tokens[-1]

    def _advance(self):
        tok = self.tokens[self.i]
        self.i += 1
        return tok

    def _expect(self, kind: str):
        tok = self._peek()
        if tok.kind != kind:
            raise KilnParseError(tok.line, tok.col, f"expected {kind}, got {tok.kind}")
        return self._advance()

    def _skip_separators(self):
        while self._peek().kind in (",", "NEWLINE"):
            self._advance()

    def _take_trailing_comment(self, leading):
        nxt = self._peek()
        if nxt.kind == "NEWLINE" and nxt.comment:
            trailing = nxt.comment
            nxt.comment = None
            if leading is None:
                return trailing
            return leading + "\n" + trailing
        return leading

    def parse_document(self) -> Document:
        root_comment = None
        if self._peek().kind == "NEWLINE" and self._peek().comment:
            root_comment = self._peek().comment
            self._peek().comment = None
        self._skip_separators()
        if root_comment is None and self._peek().comment:
            root_comment = self._peek().comment
            self._peek().comment = None
        entries = self._parse_entries_until("EOF")
        self._check_duplicate_keys(entries, scope="document")
        return Document(entries=entries, comment=root_comment)

    def _parse_entries_until(self, end_kind: str):
        entries = []
        while self._peek().kind != end_kind:
            self._skip_separators()
            if self._peek().kind == end_kind:
                break
            entries.append(self._parse_entry())
        return entries

    def _parse_entry(self) -> Entry:
        tok = self._peek()
        line, col = tok.line, tok.col
        comment = tok.comment
        self._advance()

        if tok.kind == "INCLUDE":
            comment = self._take_trailing_comment(comment)
            return Entry(key="", value=IncludeNode(path=tok.value, line=line, col=col),
                         comment=comment, line=line, col=col)

        if tok.kind not in ("WORD", "STRING"):
            raise KilnParseError(line, col, f"expected key or @include, got {tok.kind}")

        if tok.kind == "WORD":
            key, style = tok.value, "bare"
        else:
            key, style = tok.value[0], tok.value[1]

        nxt = self._peek()

        if nxt.kind in ("{", "ANCHOR"):
            anchor = None
            if nxt.kind == "ANCHOR":
                anchor = self._advance()
                if self._peek().kind != "{":
                    t = self._peek()
                    raise KilnParseError(t.line, t.col,
                                         "anchored block requires '{' after '&name'")
            self._expect("{")
            inner = self._parse_entries_until("}")
            self._expect("}")
            self._check_duplicate_keys(inner, scope=f"block '{key}'")
            obj = ObjectNode(entries=inner, line=line, col=col)
            if anchor:
                value = AnchorNode(name=anchor.value, value=obj,
                                   line=anchor.line, col=anchor.col)
            else:
                value = obj
            comment = self._take_trailing_comment(comment)
            return Entry(key=key, key_style=style, value=value,
                         comment=comment, line=line, col=col)

        self._expect(":")
        nxt = self._peek()
        if nxt.kind in ("NEWLINE", "EOF", "}", "]", ","):
            value = NullNode(line=line, col=col)
        else:
            value = self._parse_value()
        comment = self._take_trailing_comment(comment)
        return Entry(key=key, key_style=style, value=value,
                     comment=comment, line=line, col=col)

    def _parse_value(self):
        tok = self._peek()
        line, col = tok.line, tok.col
        self._advance()

        if tok.kind == "{":
            inner = self._parse_entries_until("}")
            self._expect("}")
            self._check_duplicate_keys(inner, scope="inline object")
            return ObjectNode(entries=inner, line=line, col=col)

        if tok.kind == "[":
            items = []
            while True:
                self._skip_separators()
                if self._peek().kind == "]":
                    break
                items.append(self._parse_value())
            self._expect("]")
            return ArrayNode(items=items, line=line, col=col)

        if tok.kind == "STRING":
            val, style = tok.value
            return StringNode(value=val, style=style, line=line, col=col)

        if tok.kind == "NUMBER":
            if isinstance(tok.value, int):
                return IntNode(value=tok.value, line=line, col=col)
            return FloatNode(value=tok.value, line=line, col=col)

        if tok.kind == "BOOL":
            return BoolNode(value=tok.value, line=line, col=col)

        if tok.kind == "NULL":
            return NullNode(line=line, col=col)

        if tok.kind == "ANCHOR":
            return AnchorNode(name=tok.value, value=self._parse_value(),
                              line=line, col=col)

        if tok.kind == "REF":
            return RefNode(name=tok.value, line=line, col=col)

        if tok.kind == "WORD":
            return StringNode(value=tok.value, style="bare", line=line, col=col)

        raise KilnParseError(line, col, f"expected value, got {tok.kind}")

    def _check_duplicate_keys(self, entries, scope: str):
        seen = {}
        for e in entries:
            if e.key == "":
                continue
            if e.key in seen:
                raise KilnParseError(e.line, e.col,
                                     f"duplicate key '{e.key}' in {scope}")
            seen[e.key] = e