// ts/src/errors.ts
export class KilnParseError extends Error {
  line: number;
  col: number;

  constructor(line: number, col: number, msg: string) {
    super(`line ${line}, col ${col}: ${msg}`);
    this.name = "KilnParseError";
    this.line = line;
    this.col = col;
  }
}