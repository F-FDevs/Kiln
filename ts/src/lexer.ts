// ts/src/lexer.ts
import { KilnParseError } from "./errors";

export interface Token {
  kind: string;
  value: any;
  line: number;
  col: number;
  comment: string | null;
}

const KEYWORDS: Record<string, [string, any]> = {
  true: ["BOOL", true],
  false: ["BOOL", false],
  null: ["NULL", null],
};

const BARE_START = /[A-Za-z_$]/;
const BARE_CONT = /[A-Za-z0-9_.\-/$]/;

export class Lexer {
  src: string;
  pos = 0;
  line = 1;
  col = 1;
  lastComment: string | null = null;

  constructor(src: string) {
    this.src = src;
  }

  peek(n = 0): string {
    const i = this.pos + n;
    return i < this.src.length ? this.src[i] : "";
  }

  advance(): string {
    const c = this.src[this.pos];
    this.pos++;
    if (c === "\n") {
      this.line++;
      this.col = 1;
    } else {
      this.col++;
    }
    return c;
  }

  error(msg: string): never {
    throw new KilnParseError(this.line, this.col, msg);
  }

  skipWsAndComments(): void {
    while (this.pos < this.src.length) {
      const c = this.peek();
      if (c === " " || c === "\t" || c === "\r") {
        this.advance();
      } else if (c === ">" && this.peek(1) === ">") {
        this.readComment();
      } else {
        break;
      }
    }
  }

  readComment(): void {
    const sl = this.line, sc = this.col;
    this.advance(); this.advance();
    const buf: string[] = [];
    while (this.pos < this.src.length) {
      if (this.peek() === "<" && this.peek(1) === "<") {
        this.advance(); this.advance();
        const text = buf.join("").trim();
        this.lastComment = this.lastComment === null
          ? text
          : this.lastComment + "\n" + text;
        return;
      }
      buf.push(this.advance());
    }
    throw new KilnParseError(sl, sc, "unterminated comment");
  }

  tokens(): Token[] {
    const out: Token[] = [];
    while (true) {
      this.skipWsAndComments();
      if (this.pos >= this.src.length) {
        out.push({ kind: "EOF", value: null, line: this.line, col: this.col, comment: null });
        return out;
      }

      if (this.peek() === "\n") {
        const line = this.line, col = this.col;
        this.advance();
        out.push({ kind: "NEWLINE", value: null, line, col, comment: this.lastComment });
        this.lastComment = null;
        continue;
      }

      const tok = this.nextToken();
      tok.comment = this.lastComment;
      this.lastComment = null;
      out.push(tok);
    }
  }

  nextToken(): Token {
    const c = this.peek();
    const line = this.line, col = this.col;

    if ("{}[]:,".includes(c)) {
      this.advance();
      return { kind: c, value: c, line, col, comment: null };
    }
    if (c === "&") {
      this.advance();
      return { kind: "ANCHOR", value: this.readName("anchor"), line, col, comment: null };
    }
    if (c === "*") {
      this.advance();
      return { kind: "REF", value: this.readName("reference"), line, col, comment: null };
    }
    if (c === "@") {
      this.advance();
      const word = this.readBareWord();
      if (word !== "include") this.error(`unknown directive '@${word}'`);
      this.skipWsAndComments();
      if (this.peek() !== '"' && this.peek() !== "'") {
        this.error("@include expects a quoted path");
      }
      const pathTok = this.readSimpleString(this.peek());
      return { kind: "INCLUDE", value: pathTok.value[0], line, col, comment: null };
    }
    if (c === '"') {
      if (this.peek(1) === '"' && this.peek(2) === '"') return this.readTripleString();
      return this.readSimpleString('"');
    }
    if (c === "'") return this.readSimpleString("'");
    if (c === "`") return this.readRawString();

    if (c === "+" || c === "-" || (c >= "0" && c <= "9")) {
      return this.readNumber();
    }

    if (BARE_START.test(c) || /[A-Za-z]/.test(c)) {
      const word = this.readBareWord();
      if (word in KEYWORDS) {
        const [kind, val] = KEYWORDS[word];
        return { kind, value: val, line, col, comment: null };
      }
      return { kind: "WORD", value: word, line, col, comment: null };
    }

    this.error(`unexpected character '${c}'`);
  }

  readBareWord(): string {
    const start = this.pos;
    while (this.pos < this.src.length) {
      const c = this.peek();
      if (c === "$" && this.peek(1) === "{") {
        this.advance();
        this.advance();
        while (this.pos < this.src.length && this.peek() !== "}") this.advance();
        if (this.peek() === "}") this.advance();
        else this.error("unterminated ${...} env reference");
      } else if (BARE_CONT.test(c)) {
        this.advance();
      } else {
        break;
      }
    }
    return this.src.slice(start, this.pos);
  }

  readName(what: string): string {
    const name = this.readBareWord();
    if (!name) this.error(`expected ${what} name`);
    return name;
  }

  readSimpleString(quote: string): Token {
    const line = this.line, col = this.col;
    this.advance();
    const buf: string[] = [];
    while (this.pos < this.src.length) {
      const c = this.peek();
      if (c === quote) {
        this.advance();
        return { kind: "STRING", value: [buf.join(""), quote], line, col, comment: null };
      }
      if (c === "\\") {
        this.advance();
        buf.push(this.readEscape());
      } else {
        buf.push(this.advance());
      }
    }
    throw new KilnParseError(line, col, "unterminated string");
  }

  readTripleString(): Token {
    const line = this.line, col = this.col;
    for (let i = 0; i < 3; i++) this.advance();
    const buf: string[] = [];
    while (this.pos < this.src.length) {
      if (this.peek() === '"' && this.peek(1) === '"' && this.peek(2) === '"') {
        for (let i = 0; i < 3; i++) this.advance();
        return { kind: "STRING", value: [buf.join(""), '"""'], line, col, comment: null };
      }
      if (this.peek() === "\\") {
        this.advance();
        buf.push(this.readEscape());
      } else {
        buf.push(this.advance());
      }
    }
    throw new KilnParseError(line, col, "unterminated triple string");
  }

  readRawString(): Token {
    const line = this.line, col = this.col;
    this.advance();
    const buf: string[] = [];
    while (this.pos < this.src.length) {
      if (this.peek() === "`") {
        this.advance();
        return { kind: "STRING", value: [buf.join(""), "`"], line, col, comment: null };
      }
      buf.push(this.advance());
    }
    throw new KilnParseError(line, col, "unterminated raw string");
  }

  readEscape(): string {
    const c = this.peek();
    const mapping: Record<string, string> = {
      n: "\n", t: "\t", r: "\r", b: "\b", f: "\f",
      '"': '"', "'": "'", "\\": "\\",
    };
    if (c in mapping) {
      this.advance();
      return mapping[c];
    }
    if (c === "u") {
      this.advance();
      if (this.peek() === "{") {
        this.advance();
        let hex = "";
        while (this.peek() && this.peek() !== "}") hex += this.advance();
        if (this.peek() !== "}") this.error("unterminated \\u{...} escape");
        this.advance();
        const cp = parseInt(hex, 16);
        if (Number.isNaN(cp)) this.error("invalid \\u{...} escape");
        return String.fromCodePoint(cp);
      }
      let hex = "";
      for (let i = 0; i < 4; i++) {
        if (!this.peek()) this.error("truncated \\u escape");
        hex += this.advance();
      }
      const cp = parseInt(hex, 16);
      if (Number.isNaN(cp)) this.error("invalid \\u escape");
      return String.fromCharCode(cp);
    }
    this.error(`unknown escape '\\${c}'`);
  }

  readNumber(): Token {
    const line = this.line, col = this.col;
    const start = this.pos;

    if (this.peek() === "+" || this.peek() === "-") this.advance();

    if (this.peek() === "0" && (this.peek(1) === "x" || this.peek(1) === "X")) {
      this.advance(); this.advance();
      if (!/[0-9a-fA-F_]/.test(this.peek())) this.error("expected hex digits after 0x");
      while (/[0-9a-fA-F_]/.test(this.peek())) this.advance();
      const text = this.src.slice(start, this.pos).replace(/_/g, "");
      try {
        return { kind: "NUMBER", value: BigInt(text), line, col, comment: null };
      } catch {
        this.error(`invalid hex number '${text}'`);
      }
    }

    if (this.peek() === "0" && (this.peek(1) === "b" || this.peek(1) === "B")) {
      this.advance(); this.advance();
      if (!/[01_]/.test(this.peek())) this.error("expected binary digits after 0b");
      while (/[01_]/.test(this.peek())) this.advance();
      const text = this.src.slice(start, this.pos).replace(/_/g, "");
      try {
        return { kind: "NUMBER", value: BigInt(text), line, col, comment: null };
      } catch {
        this.error(`invalid binary number '${text}'`);
      }
    }

    while (/[0-9_]/.test(this.peek())) this.advance();

    let isFloat = false;
    if (this.peek() === ".") {
      isFloat = true;
      this.advance();
      while (/[0-9_]/.test(this.peek())) this.advance();
    }
    if (this.peek() === "e" || this.peek() === "E") {
      isFloat = true;
      this.advance();
      if (this.peek() === "+" || this.peek() === "-") this.advance();
      if (!/[0-9]/.test(this.peek())) this.error("expected exponent digits");
      while (/[0-9]/.test(this.peek())) this.advance();
    }

    const text = this.src.slice(start, this.pos).replace(/_/g, "");
    if (isFloat) {
      const f = Number(text);
      if (Number.isNaN(f)) this.error(`invalid number '${text}'`);
      return { kind: "NUMBER", value: f, line, col, comment: null };
    } else {
      try {
        return { kind: "NUMBER", value: BigInt(text), line, col, comment: null };
      } catch {
        this.error(`invalid number '${text}'`);
      }
    }
  }
}