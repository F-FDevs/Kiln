# kiln/ast.py
from dataclasses import dataclass, field
from typing import Optional


@dataclass
class Node:
    line: int = 0
    col: int = 0


@dataclass
class StringNode(Node):
    value: str = ""
    style: str = '"'          # '"' | "'" | '"""' | '`' | 'bare'


@dataclass
class IntNode(Node):
    value: int = 0


@dataclass
class FloatNode(Node):
    value: float = 0.0


@dataclass
class BoolNode(Node):
    value: bool = False


@dataclass
class NullNode(Node):
    pass


@dataclass
class AnchorNode(Node):
    name: str = ""
    value: Optional[Node] = None


@dataclass
class RefNode(Node):
    name: str = ""


@dataclass
class IncludeNode(Node):
    path: str = ""


@dataclass
class ArrayNode(Node):
    items: list = field(default_factory=list)


@dataclass
class ObjectNode(Node):
    entries: list = field(default_factory=list)


@dataclass
class Entry:
    key: str = ""
    key_style: str = "bare"
    value: Optional[Node] = None
    comment: Optional[str] = None
    line: int = 0
    col: int = 0


@dataclass
class Document:
    entries: list = field(default_factory=list)
    comment: Optional[str] = None