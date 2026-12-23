# kiln/lexer.py
from dataclasses import dataclass
from typing import Optional

from .errors import KilnParseError


@dataclass
class Token:
    kind: str
    value: object
    line: int
    col: int
    comment: Optional[str] = None


KEYWORDS = {
    "true": ("BOOL", True),
    "false": ("BOOL", False),
    "null": ("NULL", None),
}

BARE_START = set("ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz_$")
BARE_CONT = BARE_START | set("0123456789.-/")


class Lexer:
    def __init__(self, src: str):
        self.src = src
        self.pos = 0
        self.line = 1
        self.col = 1
        self.last_comment: Optional[str] = None

    def _peek(self, n: int = 0) -> str:
        i = self.pos + n
        return self.src[i] if i < len(self.src) else ""

    def _advance(self) -> str:
        c = self.src[self.pos]
        self.pos += 1
        if c == "\n":
            self.line += 1
            self.col = 1
        else:
            self.col += 1
        return c

    def _error(self, msg: str):
        raise KilnParseError(self.line, self.col, msg)

    def _skip_ws_and_comments(self):
        while self.pos < len(self.src):
            c = self._peek()
            if c in " \t\r":
                self._advance()
            elif c == ">" and self._peek(1) == ">":
                self._read_comment()
            else:
                break

    def _read_comment(self):
        sl, sc = self.line, self.col
        self._advance()
        self._advance()
        buf = []
        while self.pos < len(self.src):
            if self._peek() == "<" and self._peek(1) == "<":
                self._advance()
                self._advance()
                text = "".join(buf).strip()
                self.last_comment = (
                    text if self.last_comment is None
                    else self.last_comment + "\n" + text
                )
                return
            buf.append(self._advance())
        raise KilnParseError(sl, sc, "unterminated comment")

    def tokens(self) -> list:
        out = []
        while True:
            self._skip_ws_and_comments()
            if self.pos >= len(self.src):
                out.append(Token("EOF", None, self.line, self.col))
                return out

            if self._peek() == "\n":
                line, col = self.line, self.col
                self._advance()
                tok = Token("NEWLINE", None, line, col)
                tok.comment = self.last_comment
                self.last_comment = None
                out.append(tok)
                continue

            tok = self._next_token()
            tok.comment = self.last_comment
            self.last_comment = None
            out.append(tok)

    def _next_token(self) -> Token:
        c = self._peek()
        line, col = self.line, self.col

        if c in "{}[]:,":
            self._advance()
            return Token(c, c, line, col)

        if c == "&":
            self._advance()
            return Token("ANCHOR", self._read_name("anchor"), line, col)

        if c == "*":
            self._advance()
            return Token("REF", self._read_name("reference"), line, col)

        if c == "@":
            self._advance()
            word = self._read_bare_word()
            if word != "include":
                self._error(f"unknown directive '@{word}'")
            self._skip_ws_and_comments()
            if self._peek() not in ('"', "'"):
                self._error("@include expects a quoted path")
            path = self._read_simple_string(self._peek()).value[0]
            return Token("INCLUDE", path, line, col)

        if c == '"':
            if self._peek(1) == '"' and self._peek(2) == '"':
                return self._read_triple_string()
            return self._read_simple_string('"')
        if c == "'":
            return self._read_simple_string("'")
        if c == "`":
            return self._read_raw_string()

        if c in "+-" or c.isdigit():
            return self._read_number()

        if c in BARE_START or c.isalpha():
            word = self._read_bare_word()
            if word in KEYWORDS:
                kind, val = KEYWORDS[word]
                return Token(kind, val, line, col)
            return Token("WORD", word, line, col)

        self._error(f"unexpected character {c!r}")

    def _read_bare_word(self) -> str:
        start = self.pos
        while self.pos < len(self.src):
            c = self._peek()
            if c == "$" and self._peek(1) == "{":
                # ${...} env reference — consume through the closing }
                self._advance()  # $
                self._advance()  # {
                while self.pos < len(self.src) and self._peek() != "}":
                    self._advance()
                if self._peek() == "}":
                    self._advance()
                else:
                    self._error("unterminated ${...} env reference")
            elif c in BARE_CONT or c.isalnum():
                self._advance()
            else:
                break
        return self.src[start:self.pos]

    def _read_name(self, what: str) -> str:
        name = self._read_bare_word()
        if not name:
            self._error(f"expected {what} name")
        return name

    def _read_simple_string(self, quote: str) -> Token:
        line, col = self.line, self.col
        self._advance()
        buf = []
        while self.pos < len(self.src):
            c = self._peek()
            if c == quote:
                self._advance()
                return Token("STRING", ("".join(buf), quote), line, col)
            if c == "\\":
                self._advance()
                buf.append(self._read_escape())
            else:
                buf.append(self._advance())
        raise KilnParseError(line, col, "unterminated string")

    def _read_triple_string(self) -> Token:
        line, col = self.line, self.col
        for _ in range(3):
            self._advance()
        buf = []
        while self.pos < len(self.src):
            if self._peek() == '"' and self._peek(1) == '"' and self._peek(2) == '"':
                for _ in range(3):
                    self._advance()
                return Token("STRING", ("".join(buf), '"""'), line, col)
            if self._peek() == "\\":
                self._advance()
                buf.append(self._read_escape())
            else:
                buf.append(self._advance())
        raise KilnParseError(line, col, "unterminated triple string")

    def _read_raw_string(self) -> Token:
        line, col = self.line, self.col
        self._advance()
        buf = []
        while self.pos < len(self.src):
            if self._peek() == "`":
                self._advance()
                return Token("STRING", ("".join(buf), "`"), line, col)
            buf.append(self._advance())
        raise KilnParseError(line, col, "unterminated raw string")

    def _read_escape(self) -> str:
        c = self._peek()
        mapping = {
            "n": "\n", "t": "\t", "r": "\r", "b": "\b", "f": "\f",
            '"': '"', "'": "'", "\\": "\\",
        }
        if c in mapping:
            self._advance()
            return mapping[c]
        if c == "u":
            self._advance()
            if self._peek() == "{":
                self._advance()
                digits = []
                while self._peek() and self._peek() != "}":
                    digits.append(self._advance())
                if self._peek() != "}":
                    self._error("unterminated \\u{...} escape")
                self._advance()
                try:
                    return chr(int("".join(digits), 16))
                except (ValueError, OverflowError):
                    self._error("invalid \\u{...} escape")
            digits = []
            for _ in range(4):
                if not self._peek():
                    self._error("truncated \\u escape")
                digits.append(self._advance())
            try:
                return chr(int("".join(digits), 16))
            except ValueError:
                self._error("invalid \\u escape")
        self._error(f"unknown escape '\\{c}'")

    def _read_number(self) -> Token:
        line, col = self.line, self.col
        start = self.pos

        if self._peek() in "+-":
            self._advance()

        if self._peek() == "0" and self._peek(1) in "xX":
            self._advance(); self._advance()
            if not (self._peek().isalnum() or self._peek() == "_"):
                self._error("expected hex digits after 0x")
            while self._peek().isalnum() or self._peek() == "_":
                self._advance()
            text = self.src[start:self.pos].replace("_", "")
            try:
                return Token("NUMBER", int(text, 16), line, col)
            except ValueError:
                self._error(f"invalid hex number {text!r}")

        if self._peek() == "0" and self._peek(1) in "bB":
            self._advance(); self._advance()
            if self._peek() not in "01_":
                self._error("expected binary digits after 0b")
            while self._peek() in "01_":
                self._advance()
            text = self.src[start:self.pos].replace("_", "")
            try:
                return Token("NUMBER", int(text, 2), line, col)
            except ValueError:
                self._error(f"invalid binary number {text!r}")

        while self._peek().isdigit() or self._peek() == "_":
            self._advance()

        is_float = False
        if self._peek() == ".":
            is_float = True
            self._advance()
            while self._peek().isdigit() or self._peek() == "_":
                self._advance()

        if self._peek() in "eE":
            is_float = True
            self._advance()
            if self._peek() in "+-":
                self._advance()
            if not self._peek().isdigit():
                self._error("expected exponent digits")
            while self._peek().isdigit():
                self._advance()

        text = self.src[start:self.pos].replace("_", "")
        if is_float:
            try:
                return Token("NUMBER", float(text), line, col)
            except ValueError:
                self._error(f"invalid number {text!r}")
        else:
            try:
                return Token("NUMBER", int(text, 10), line, col)
            except ValueError:
                self._error(f"invalid number {text!r}")