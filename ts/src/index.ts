// ts/src/index.ts
import * as fs from "fs";
import * as path from "path";
import { Document } from "./ast";
import { KilnParseError } from "./errors";
import { Parser } from "./parser";
import { resolve } from "./resolve";
import { serialize } from "./serialize";

export { KilnParseError } from "./errors";
export {
  Document, Entry,
  StringNode, IntNode, FloatNode, BoolNode, NullNode,
  AnchorNode, RefNode, IncludeNode, ArrayNode, ObjectNode,
} from "./ast";

function bigintSafe(n: bigint): number | bigint {
  return n >= BigInt(Number.MIN_SAFE_INTEGER) && n <= BigInt(Number.MAX_SAFE_INTEGER)
    ? Number(n)
    : n;
}

export function makeConfig(obj: Record<string, any>): any {
  const target: Record<string, any> = {};
  for (const k of Object.keys(obj)) target[k] = wrapValue(obj[k]);

  return new Proxy(target, {
    get(t, prop, receiver) {
      if (typeof prop === "string" && prop.includes(".") && !(prop in t)) {
        let cur: any = t;
        for (const part of prop.split(".")) {
          if (cur === null || typeof cur !== "object" || !(part in cur)) return undefined;
          cur = cur[part];
        }
        return cur;
      }
      return Reflect.get(t, prop, receiver);
    },
    has(t, prop) {
      if (typeof prop === "string" && prop.includes(".") && !(prop in t)) {
        let cur: any = t;
        for (const part of prop.split(".")) {
          if (cur === null || typeof cur !== "object" || !(part in cur)) return false;
          cur = cur[part];
        }
        return true;
      }
      return Reflect.has(t, prop);
    },
  });
}

function wrapValue(v: any): any {
  if (Array.isArray(v)) return v.map(wrapValue);
  if (v && typeof v === "object" && !(v instanceof Date)) {
    return makeConfig(v);
  }
  return v;
}

export function toDict(node: any): any {
  if (!node) return null;
  if (node.entries && !node.kind) {
    const obj: Record<string, any> = {};
    for (const e of node.entries) {
      if (e.key) obj[e.key] = toDict(e.value);
    }
    return makeConfig(obj);
  }
  switch (node.kind) {
    case "Object": {
      const obj: Record<string, any> = {};
      for (const e of node.entries) obj[e.key] = toDict(e.value);
      return makeConfig(obj);
    }
    case "Array": return node.items.map((x: any) => toDict(x));
    case "String": case "Float": case "Bool": return node.value;
    case "Int": return bigintSafe(node.value);
    case "Null": return null;
    case "Anchor": return toDict(node.value);
    case "Ref":
      throw new KilnParseError(node.line, node.col, `unresolved reference *${node.name}`);
    case "Include": return null;
    default: return null;
  }
}

export function loads(
  src: string,
  baseDir = ".",
  opts: { asDict?: boolean; env?: boolean } = {}
): any {
  const { asDict = false, env = true } = opts;
  let doc = new Parser(src).parseDocument();
  doc = resolve(doc, baseDir, env);
  return asDict ? toDict(doc) : doc;
}

export function dumps(doc: Document): string {
  return serialize(doc);
}

export function loadFile(
  filePath?: string,
  opts: { asDict?: boolean; env?: boolean } = {}
): any {
  const { asDict = true, env = true } = opts;
  let p = filePath;
  if (!p) {
    p = "config.kl";
  } else if (fs.existsSync(p) && fs.statSync(p).isDirectory()) {
    p = path.join(p, "config.kl");
  }
  const src = fs.readFileSync(p, "utf-8");
  const baseDir = path.dirname(path.resolve(p));
  return loads(src, baseDir, { asDict, env });
}

export function dumpFile(doc: Document, filePath: string): void {
  fs.writeFileSync(filePath, dumps(doc), "utf-8");
}