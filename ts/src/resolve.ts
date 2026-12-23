// ts/src/resolve.ts
import * as fs from "fs";
import * as path from "path";
import {
  Node, Entry, Document, ObjectNode,
  createEntry,
} from "./ast";
import { KilnParseError } from "./errors";
import { Parser } from "./parser";

export function resolve(doc: Document, baseDir = ".", env = true): Document {
  doc = expandIncludes(doc, baseDir, new Set());
  const anchors: Record<string, Node> = {};
  collectAnchors(doc.entries, anchors);
  resolveAnchors(anchors);
  doc = replaceRefsDoc(doc, anchors);
  if (env) doc = expandEnvDoc(doc);
  checkDuplicates(doc.entries, "document");
  return doc;
}

function expandIncludes(doc: Document, baseDir: string, seen: Set<string>): Document {
  const out: Entry[] = [];
  for (const e of doc.entries) {
    if (e.value && e.value.kind === "Include") {
      const full = path.join(baseDir, e.value.path);
      if (!fs.existsSync(full)) {
        throw new KilnParseError(e.line, e.col, `include not found: ${full}`);
      }
      const real = fs.realpathSync(full);
      if (seen.has(real)) {
        throw new KilnParseError(e.line, e.col, `include cycle detected: ${e.value.path}`);
      }
      const src = fs.readFileSync(full, "utf-8");
      let sub = new Parser(src).parseDocument();
      sub = expandIncludes(sub, path.dirname(path.resolve(full)), new Set([...seen, real]));
      if (e.comment && sub.entries.length) {
        const first = sub.entries[0];
        first.comment = first.comment === null
          ? e.comment
          : e.comment + "\n" + first.comment;
      } else if (e.comment) {
        doc.comment = doc.comment === null
          ? e.comment
          : doc.comment + "\n" + e.comment;
      }
      out.push(...sub.entries);
    } else {
      expandIncludesInValue(e.value, baseDir, seen);
      out.push(e);
    }
  }
  return { entries: out, comment: doc.comment };
}

function expandIncludesInValue(v: Node | null, baseDir: string, seen: Set<string>): void {
  if (!v) return;
  if (v.kind === "Object") {
    const sub = expandIncludes({ entries: v.entries, comment: null }, baseDir, seen);
    v.entries = sub.entries;
  } else if (v.kind === "Array") {
    for (const item of v.items) expandIncludesInValue(item, baseDir, seen);
  } else if (v.kind === "Anchor") {
    expandIncludesInValue(v.value, baseDir, seen);
  }
}

function collectAnchors(entries: Entry[], anchors: Record<string, Node>): void {
  for (const e of entries) collectAnchorsValue(e.value, anchors);
}

function collectAnchorsValue(v: Node | null, anchors: Record<string, Node>): void {
  if (!v) return;
  if (v.kind === "Anchor") {
    if (v.name in anchors) {
      throw new KilnParseError(v.line, v.col, `duplicate anchor &${v.name}`);
    }
    anchors[v.name] = v.value || { kind: "Null", line: v.line, col: v.col };
    collectAnchorsValue(v.value, anchors);
  } else if (v.kind === "Object") {
    collectAnchors(v.entries, anchors);
  } else if (v.kind === "Array") {
    for (const item of v.items) collectAnchorsValue(item, anchors);
  }
}

function resolveAnchors(anchors: Record<string, Node>): void {
  const names = Object.keys(anchors);
  for (let pass = 0; pass <= names.length; pass++) {
    let changed = false;
    for (const name of names) {
      const val = anchors[name];
      if (hasRef(val)) {
        anchors[name] = replaceRefs(val, anchors, 0, 0);
        changed = true;
      }
    }
    if (!changed) return;
  }
  throw new KilnParseError(0, 0, "anchor reference cycle");
}

function hasRef(v: Node): boolean {
  if (v.kind === "Ref") return true;
  if (v.kind === "Anchor") return v.value ? hasRef(v.value) : false;
  if (v.kind === "Object") return v.entries.some(e => e.value ? hasRef(e.value) : false);
  if (v.kind === "Array") return v.items.some(hasRef);
  return false;
}

function replaceRefsDoc(doc: Document, anchors: Record<string, Node>): Document {
  for (const e of doc.entries) {
    if (e.value) e.value = replaceRefs(e.value, anchors, e.line, e.col);
  }
  return doc;
}

function replaceRefs(v: Node, anchors: Record<string, Node>, line: number, col: number): Node {
  if (v.kind === "Ref") {
    if (!(v.name in anchors)) {
      throw new KilnParseError(line, col, `undefined anchor *${v.name}`);
    }
    return deepCopy(anchors[v.name]);
  }
  if (v.kind === "Anchor") {
    if (v.value) v.value = replaceRefs(v.value, anchors, line, col);
    return v;
  }
  if (v.kind === "Object") {
    for (const e of v.entries) {
      if (e.value) e.value = replaceRefs(e.value, anchors, e.line, e.col);
    }
    return v;
  }
  if (v.kind === "Array") {
    v.items = v.items.map(x => replaceRefs(x, anchors, line, col));
    return v;
  }
  return v;
}

function deepCopy(n: Node): Node {
  switch (n.kind) {
    case "Object":
      return {
        kind: "Object",
        entries: n.entries.map(e => createEntry(
          e.key, e.key_style,
          e.value ? deepCopy(e.value) : null,
          e.comment, e.line, e.col
        )),
        line: n.line, col: n.col,
      };
    case "Array":
      return { kind: "Array", items: n.items.map(deepCopy), line: n.line, col: n.col };
    case "Anchor":
      return {
        kind: "Anchor", name: n.name,
        value: n.value ? deepCopy(n.value) : null,
        line: n.line, col: n.col,
      };
    case "String":
      return { kind: "String", value: n.value, style: n.style, line: n.line, col: n.col };
    case "Ref":
      return { kind: "Ref", name: n.name, line: n.line, col: n.col };
    case "Include":
      return { kind: "Include", path: n.path, line: n.line, col: n.col };
    case "Int":
      return { kind: "Int", value: n.value, line: n.line, col: n.col };
    case "Float":
      return { kind: "Float", value: n.value, line: n.line, col: n.col };
    case "Bool":
      return { kind: "Bool", value: n.value, line: n.line, col: n.col };
    case "Null":
      return { kind: "Null", line: n.line, col: n.col };
  }
}

function checkDuplicates(entries: Entry[], scope: string): void {
  const seen = new Set<string>();
  for (const e of entries) {
    if (e.key === "") continue;
    if (seen.has(e.key)) {
      throw new KilnParseError(e.line, e.col, `duplicate key '${e.key}' in ${scope}`);
    }
    seen.add(e.key);
    if (e.value && e.value.kind === "Object") {
      checkDuplicates(e.value.entries, `block '${e.key}'`);
    } else if (e.value && e.value.kind === "Anchor" &&
               e.value.value && e.value.value.kind === "Object") {
      checkDuplicates(e.value.value.entries, `block '${e.key}'`);
    }
  }
}

function expandEnvDoc(doc: Document): Document {
  for (const e of doc.entries) {
    if (e.value) e.value = expandEnv(e.value);
  }
  return doc;
}

function expandEnv(v: Node): Node {
  if (v.kind === "String") {
    if (v.style === "`") return v;
    v.value = expandEnvStr(v.value);
    return v;
  }
  if (v.kind === "Object") {
    for (const e of v.entries) {
      if (e.value) e.value = expandEnv(e.value);
    }
    return v;
  }
  if (v.kind === "Array") {
    v.items = v.items.map(expandEnv);
    return v;
  }
  if (v.kind === "Anchor") {
    if (v.value) v.value = expandEnv(v.value);
    return v;
  }
  return v;
}

function expandEnvStr(s: string): string {
  let out = "";
  let i = 0;
  const n = s.length;
  while (i < n) {
    const c = s[i];
    if (c === "$" && i + 1 < n && s[i + 1] === "$") {
      out += "$";
      i += 2;
    } else if (c === "$" && i + 1 < n && s[i + 1] === "{") {
      const end = s.indexOf("}", i + 2);
      if (end === -1) { out += s.slice(i); break; }
      out += process.env[s.slice(i + 2, end)] ?? "";
      i = end + 1;
    } else if (c === "$" && i + 1 < n && /[A-Za-z0-9_]/.test(s[i + 1])) {
      let j = i + 1;
      while (j < n && /[A-Za-z0-9_]/.test(s[j])) j++;
      out += process.env[s.slice(i + 1, j)] ?? "";
      i = j;
    } else {
      out += c;
      i++;
    }
  }
  return out;
}