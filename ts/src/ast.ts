// ts/src/ast.ts
export interface BaseNode {
  line: number;
  col: number;
}

export interface StringNode extends BaseNode {
  kind: "String";
  value: string;
  style: string;
}
export interface IntNode extends BaseNode {
  kind: "Int";
  value: bigint;
}
export interface FloatNode extends BaseNode {
  kind: "Float";
  value: number;
}
export interface BoolNode extends BaseNode {
  kind: "Bool";
  value: boolean;
}
export interface NullNode extends BaseNode {
  kind: "Null";
}
export interface AnchorNode extends BaseNode {
  kind: "Anchor";
  name: string;
  value: Node | null;
}
export interface RefNode extends BaseNode {
  kind: "Ref";
  name: string;
}
export interface IncludeNode extends BaseNode {
  kind: "Include";
  path: string;
}
export interface ArrayNode extends BaseNode {
  kind: "Array";
  items: Node[];
}
export interface ObjectNode extends BaseNode {
  kind: "Object";
  entries: Entry[];
}

export type Node =
  | StringNode | IntNode | FloatNode | BoolNode | NullNode
  | AnchorNode | RefNode | IncludeNode | ArrayNode | ObjectNode;

export interface Entry {
  key: string;
  key_style: string;
  value: Node | null;
  comment: string | null;
  line: number;
  col: number;
}

export interface Document {
  entries: Entry[];
  comment: string | null;
}

export const createEntry = (
  key: string, key_style: string, value: Node | null,
  comment: string | null, line: number, col: number
): Entry => ({ key, key_style, value, comment, line, col });