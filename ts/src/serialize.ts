// ts/src/serialize.ts
import {
  Node, Entry, Document, ObjectNode,
} from "./ast";

const INLINE_THRESHOLD = 60;

export function serialize(doc: Document): string {
  const out: string[] = [];
  if (doc.comment) out.push(`>> ${doc.comment} <<`);
  const body = emitEntries(doc.entries, 0);
  if (body) out.push(body);
  return out.length ? out.join("\n") + "\n" : "";
}

function emitEntries(entries: Entry[], indent: number): string {
  const lines: string[] = [];
  const pad = "  ".repeat(indent);
  const keyLen = Math.max(0, ...entries.filter(e => e.key).map(e => keyText(e).length));
  for (const e of entries) lines.push(...emitEntry(e, indent, pad, keyLen));
  return lines.join("\n");
}

function keyText(e: Entry): string {
  return e.key_style === "bare" ? e.key : `"${e.key}"`;
}

function emitEntry(e: Entry, indent: number, pad: string, keyLen: number): string[] {
  if (e.value && e.value.kind === "Include") {
    let line = `${pad}@include "${e.value.path}"`;
    if (e.comment) line += `  >> ${e.comment} <<`;
    return [line];
  }

  const key = keyText(e);

  if (e.value && e.value.kind === "Anchor" &&
      e.value.value && e.value.value.kind === "Object") {
    const out: string[] = [];
    if (e.comment) out.push(`${pad}>> ${e.comment} <<`);
    out.push(`${pad}${key} &${e.value.name} {`);
    const body = emitEntries(e.value.value.entries, indent + 1);
    if (body) out.push(body);
    out.push(`${pad}}`);
    return out;
  }

  if (e.value && e.value.kind === "Object" && !canInline(e.value)) {
    const out: string[] = [];
    if (e.comment) out.push(`${pad}>> ${e.comment} <<`);
    out.push(`${pad}${key} {`);
    const body = emitEntries(e.value.entries, indent + 1);
    if (body) out.push(body);
    out.push(`${pad}}`);
    return out;
  }

  const val = emitValue(e.value, indent, false);
  const aligned = key.padEnd(keyLen);
  let line = `${pad}${aligned} : ${val}`;
  if (e.comment) line += `  >> ${e.comment} <<`;
  return [line];
}

function canInline(node: Node): boolean {
  return emitValue(node, 0, true).length <= INLINE_THRESHOLD;
}

function emitValue(v: Node | null, indent: number, inlineContext: boolean): string {
  if (!v) return "null";
  switch (v.kind) {
    case "String": return emitString(v);
    case "Int": return v.value.toString();
    case "Float": {
      const s = String(v.value);
      return s.includes(".") || s.includes("e") || s.includes("E") ? s : s + ".0";
    }
    case "Bool": return v.value ? "true" : "false";
    case "Null": return "null";
    case "Anchor":
      return "&" + v.name + " " + emitValue(v.value, indent, inlineContext);
    case "Ref": return "*" + v.name;
    case "Include": return `@include "${v.path}"`;
    case "Array": {
      if (inlineContext || canInline(v)) {
        const inner = v.items.map(x => emitValue(x, indent, true)).join(", ");
        return "[" + inner + "]";
      }
      const pad = "  ".repeat(indent + 1);
      const lines = v.items.map(x => pad + emitValue(x, indent + 1, false));
      return "[\n" + lines.join("\n") + "\n" + "  ".repeat(indent) + "]";
    }
    case "Object": {
      if (inlineContext || canInline(v)) {
        const inner = v.entries
          .map(e => keyText(e) + ": " + emitValue(e.value, indent, true))
          .join(", ");
        return "{" + inner + "}";
      }
      const pad = "  ".repeat(indent + 1);
      const lines = v.entries.map(
        e => pad + keyText(e) + ": " + emitValue(e.value, indent + 1, true)
      );
      return "{\n" + lines.join("\n") + "\n" + "  ".repeat(indent) + "}";
    }
  }
}

function emitString(s: { value: string; style: string }): string {
  if (s.style === "bare" && isBareOk(s.value)) return s.value;
  if (s.style === "`") return "`" + s.value + "`";
  if (s.style === '"""') return '"""' + escapeStr(s.value, '"') + '"""';
  if (s.style === "'") return "'" + escapeStr(s.value, "'") + "'";
  return '"' + escapeStr(s.value, '"') + '"';
}

function isBareOk(s: string): boolean {
  if (!s) return false;
  if (!/[A-Za-z_]/.test(s[0])) return false;
  return [...s].every(c => /[A-Za-z0-9_.\-/]/.test(c));
}

function escapeStr(s: string, quote: string): string {
  let out = "";
  for (const c of s) {
    if (c === "\n") out += "\\n";
    else if (c === "\t") out += "\\t";
    else if (c === "\r") out += "\\r";
    else if (c === "\b") out += "\\b";
    else if (c === "\f") out += "\\f";
    else if (c === "\\") out += "\\\\";
    else if (c === quote) out += "\\" + quote;
    else if (c.codePointAt(0)! < 0x20) out += `\\u{${c.codePointAt(0)!.toString(16).toUpperCase()}}`;
    else out += c;
  }
  return out;
}