// ts/src/parser.ts
import {
  Node, Entry, Document, ObjectNode,
  createEntry,
} from "./ast";
import { KilnParseError } from "./errors";
import { Lexer, Token } from "./lexer";

export class Parser {
  tokens: Token[];
  i = 0;

  constructor(src: string) {
    this.tokens = new Lexer(src).tokens();
  }

  peek(n = 0): Token {
    const j = this.i + n;
    return j < this.tokens.length ? this.tokens[j] : this.tokens[this.tokens.length - 1];
  }

  advance(): Token {
    return this.tokens[this.i++];
  }

  expect(kind: string): Token {
    const tok = this.peek();
    if (tok.kind !== kind) {
      throw new KilnParseError(tok.line, tok.col, `expected ${kind}, got ${tok.kind}`);
    }
    return this.advance();
  }

  skipSeparators(): void {
    while (this.peek().kind === "," || this.peek().kind === "NEWLINE") this.advance();
  }

  takeTrailingComment(leading: string | null): string | null {
    const nxt = this.peek();
    if (nxt.kind === "NEWLINE" && nxt.comment) {
      const trailing = nxt.comment;
      nxt.comment = null;
      if (leading === null) return trailing;
      return leading + "\n" + trailing;
    }
    return leading;
  }

  parseDocument(): Document {
    let rootComment: string | null = null;
    if (this.peek().kind === "NEWLINE" && this.peek().comment) {
      rootComment = this.peek().comment;
      this.peek().comment = null;
    }
    this.skipSeparators();
    if (rootComment === null && this.peek().comment) {
      rootComment = this.peek().comment;
      this.peek().comment = null;
    }
    const entries = this.parseEntriesUntil("EOF");
    this.checkDuplicateKeys(entries, "document");
    return { entries, comment: rootComment };
  }

  parseEntriesUntil(endKind: string): Entry[] {
    const entries: Entry[] = [];
    while (this.peek().kind !== endKind) {
      this.skipSeparators();
      if (this.peek().kind === endKind) break;
      entries.push(this.parseEntry());
    }
    return entries;
  }

  parseEntry(): Entry {
    const tok = this.peek();
    const line = tok.line, col = tok.col;
    let comment = tok.comment;
    this.advance();

    if (tok.kind === "INCLUDE") {
      comment = this.takeTrailingComment(comment);
      return createEntry(
        "", "bare",
        { kind: "Include", path: tok.value, line, col },
        comment, line, col
      );
    }

    if (tok.kind !== "WORD" && tok.kind !== "STRING") {
      throw new KilnParseError(line, col, `expected key or @include, got ${tok.kind}`);
    }

    let key: string, style: string;
    if (tok.kind === "WORD") {
      key = tok.value;
      style = "bare";
    } else {
      key = tok.value[0];
      style = tok.value[1];
    }

    let nxt = this.peek();

    if (nxt.kind === "{" || nxt.kind === "ANCHOR") {
      let anchor: Token | null = null;
      if (nxt.kind === "ANCHOR") {
        anchor = this.advance();
        if (this.peek().kind !== "{") {
          const t = this.peek();
          throw new KilnParseError(t.line, t.col, "anchored block requires '{' after '&name'");
        }
      }
      this.expect("{");
      const inner = this.parseEntriesUntil("}");
      this.expect("}");
      this.checkDuplicateKeys(inner, `block '${key}'`);
      const obj: ObjectNode = { kind: "Object", entries: inner, line, col };
      let value: Node = obj;
      if (anchor) {
        value = {
          kind: "Anchor", name: anchor.value, value: obj,
          line: anchor.line, col: anchor.col,
        };
      }
      comment = this.takeTrailingComment(comment);
      return createEntry(key, style, value, comment, line, col);
    }

    this.expect(":");
    nxt = this.peek();
    let value: Node;
    if (nxt.kind === "NEWLINE" || nxt.kind === "EOF" ||
        nxt.kind === "}" || nxt.kind === "]" || nxt.kind === ",") {
      value = { kind: "Null", line, col };
    } else {
      value = this.parseValue();
    }
    comment = this.takeTrailingComment(comment);
    return createEntry(key, style, value, comment, line, col);
  }

  parseValue(): Node {
    const tok = this.peek();
    const line = tok.line, col = tok.col;
    this.advance();

    if (tok.kind === "{") {
      const inner = this.parseEntriesUntil("}");
      this.expect("}");
      this.checkDuplicateKeys(inner, "inline object");
      return { kind: "Object", entries: inner, line, col };
    }
    if (tok.kind === "[") {
      const items: Node[] = [];
      while (true) {
        this.skipSeparators();
        if (this.peek().kind === "]") break;
        items.push(this.parseValue());
      }
      this.expect("]");
      return { kind: "Array", items, line, col };
    }
    if (tok.kind === "STRING") {
      return { kind: "String", value: tok.value[0], style: tok.value[1], line, col };
    }
    if (tok.kind === "NUMBER") {
      if (typeof tok.value === "bigint") {
        return { kind: "Int", value: tok.value, line, col };
      }
      return { kind: "Float", value: tok.value, line, col };
    }
    if (tok.kind === "BOOL") {
      return { kind: "Bool", value: tok.value, line, col };
    }
    if (tok.kind === "NULL") {
      return { kind: "Null", line, col };
    }
    if (tok.kind === "ANCHOR") {
      return { kind: "Anchor", name: tok.value, value: this.parseValue(), line, col };
    }
    if (tok.kind === "REF") {
      return { kind: "Ref", name: tok.value, line, col };
    }
    if (tok.kind === "WORD") {
      return { kind: "String", value: tok.value, style: "bare", line, col };
    }
    throw new KilnParseError(line, col, `expected value, got ${tok.kind}`);
  }

  checkDuplicateKeys(entries: Entry[], scope: string): void {
    const seen = new Set<string>();
    for (const e of entries) {
      if (e.key === "") continue;
      if (seen.has(e.key)) {
        throw new KilnParseError(e.line, e.col, `duplicate key '${e.key}' in ${scope}`);
      }
      seen.add(e.key);
    }
  }
}