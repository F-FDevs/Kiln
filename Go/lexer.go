// Go/lexer.go
package kiln

import (
	"strconv"
	"strings"
)

type TokenKind string

const (
	TokWord     TokenKind = "WORD"
	TokString   TokenKind = "STRING"
	TokNumber   TokenKind = "NUMBER"
	TokBool     TokenKind = "BOOL"
	TokNull     TokenKind = "NULL"
	TokAnchor   TokenKind = "ANCHOR"
	TokRef      TokenKind = "REF"
	TokInclude  TokenKind = "INCLUDE"
	TokLBrace   TokenKind = "{"
	TokRBrace   TokenKind = "}"
	TokLBracket TokenKind = "["
	TokRBracket TokenKind = "]"
	TokColon    TokenKind = ":"
	TokComma    TokenKind = ","
	TokNewline  TokenKind = "NEWLINE"
	TokEOF      TokenKind = "EOF"
)

type Token struct {
	Kind    TokenKind
	StrVal  string
	IntVal  int64
	FltVal  float64
	BoolVal bool
	Style   string
	Line    int
	Col     int
	Comment string
}

type Lexer struct {
	src         []rune
	pos         int
	line        int
	col         int
	lastComment string
}

func NewLexer(src string) *Lexer {
	return &Lexer{src: []rune(src), line: 1, col: 1}
}

func (l *Lexer) peek(offset int) rune {
	i := l.pos + offset
	if i >= len(l.src) {
		return 0
	}
	return l.src[i]
}

func (l *Lexer) advance() rune {
	c := l.src[l.pos]
	l.pos++
	if c == '\n' {
		l.line++
		l.col = 1
	} else {
		l.col++
	}
	return c
}

func (l *Lexer) error(msg string) error {
	return newError(l.line, l.col, msg)
}

func isBareStart(c rune) bool {
	return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || c == '_' || c == '$'
}

func isBareCont(c rune) bool {
	return isBareStart(c) || (c >= '0' && c <= '9') || c == '.' || c == '-' || c == '/'
}

func (l *Lexer) skipWsAndComments() error {
	for l.pos < len(l.src) {
		c := l.peek(0)
		if c == ' ' || c == '\t' || c == '\r' {
			l.advance()
		} else if c == '>' && l.peek(1) == '>' {
			if err := l.readComment(); err != nil {
				return err
			}
		} else {
			break
		}
	}
	return nil
}

func (l *Lexer) readComment() error {
	sl, sc := l.line, l.col
	l.advance()
	l.advance()
	var buf strings.Builder
	for l.pos < len(l.src) {
		if l.peek(0) == '<' && l.peek(1) == '<' {
			l.advance()
			l.advance()
			text := strings.TrimSpace(buf.String())
			if l.lastComment == "" {
				l.lastComment = text
			} else {
				l.lastComment += "\n" + text
			}
			return nil
		}
		buf.WriteRune(l.advance())
	}
	return newError(sl, sc, "unterminated comment")
}

func (l *Lexer) Tokenize() ([]Token, error) {
	var tokens []Token
	for {
		if err := l.skipWsAndComments(); err != nil {
			return nil, err
		}
		if l.pos >= len(l.src) {
			tokens = append(tokens, Token{Kind: TokEOF, Line: l.line, Col: l.col})
			return tokens, nil
		}
		c := l.peek(0)
		line, col := l.line, l.col
		if c == '\n' {
			l.advance()
			tokens = append(tokens, Token{Kind: TokNewline, Line: line, Col: col, Comment: l.lastComment})
			l.lastComment = ""
			continue
		}
		tok, err := l.nextToken()
		if err != nil {
			return nil, err
		}
		tok.Comment = l.lastComment
		l.lastComment = ""
		tokens = append(tokens, tok)
	}
}

func (l *Lexer) nextToken() (Token, error) {
	c := l.peek(0)
	line, col := l.line, l.col

	switch c {
	case '{':
		l.advance()
		return Token{Kind: TokLBrace, Line: line, Col: col}, nil
	case '}':
		l.advance()
		return Token{Kind: TokRBrace, Line: line, Col: col}, nil
	case '[':
		l.advance()
		return Token{Kind: TokLBracket, Line: line, Col: col}, nil
	case ']':
		l.advance()
		return Token{Kind: TokRBracket, Line: line, Col: col}, nil
	case ':':
		l.advance()
		return Token{Kind: TokColon, Line: line, Col: col}, nil
	case ',':
		l.advance()
		return Token{Kind: TokComma, Line: line, Col: col}, nil
	case '&':
		l.advance()
		name := l.readBareWord()
		if name == "" {
			return Token{}, newError(line, col, "expected anchor name")
		}
		return Token{Kind: TokAnchor, StrVal: name, Line: line, Col: col}, nil
	case '*':
		l.advance()
		name := l.readBareWord()
		if name == "" {
			return Token{}, newError(line, col, "expected reference name")
		}
		return Token{Kind: TokRef, StrVal: name, Line: line, Col: col}, nil
	case '@':
		l.advance()
		word := l.readBareWord()
		if word != "include" {
			return Token{}, newError(line, col, "unknown directive '@"+word+"'")
		}
		if err := l.skipWsAndComments(); err != nil {
			return Token{}, err
		}
		if l.peek(0) != '"' && l.peek(0) != '\'' {
			return Token{}, newError(l.line, l.col, "@include expects a quoted path")
		}
		s, _, err := l.readSimpleString(l.peek(0))
		if err != nil {
			return Token{}, err
		}
		return Token{Kind: TokInclude, StrVal: s, Line: line, Col: col}, nil
	case '"':
		if l.peek(1) == '"' && l.peek(2) == '"' {
			s, err := l.readTripleString()
			if err != nil {
				return Token{}, err
			}
			return Token{Kind: TokString, StrVal: s, Style: `"""`, Line: line, Col: col}, nil
		}
		s, err := l.readQuotedString('"')
		if err != nil {
			return Token{}, err
		}
		return Token{Kind: TokString, StrVal: s, Style: `"`, Line: line, Col: col}, nil
	case '\'':
		s, err := l.readQuotedString('\'')
		if err != nil {
			return Token{}, err
		}
		return Token{Kind: TokString, StrVal: s, Style: `'`, Line: line, Col: col}, nil
	case '`':
		s, err := l.readRawString()
		if err != nil {
			return Token{}, err
		}
		return Token{Kind: TokString, StrVal: s, Style: "`", Line: line, Col: col}, nil
	}

	if c == '+' || c == '-' || (c >= '0' && c <= '9') {
		return l.readNumber()
	}

	if isBareStart(c) || (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') {
		word := l.readBareWord()
		switch word {
		case "true":
			return Token{Kind: TokBool, BoolVal: true, Line: line, Col: col}, nil
		case "false":
			return Token{Kind: TokBool, BoolVal: false, Line: line, Col: col}, nil
		case "null":
			return Token{Kind: TokNull, Line: line, Col: col}, nil
		}
		return Token{Kind: TokWord, StrVal: word, Line: line, Col: col}, nil
	}

	return Token{}, newError(line, col, "unexpected character '"+string(c)+"'")
}

func (l *Lexer) readBareWord() string {
	var sb strings.Builder
	for l.pos < len(l.src) {
		c := l.peek(0)
		if c == '$' && l.peek(1) == '{' {
			sb.WriteRune(l.advance()) // $
			sb.WriteRune(l.advance()) // {
			for l.pos < len(l.src) && l.peek(0) != '}' {
				sb.WriteRune(l.advance())
			}
			if l.pos < len(l.src) {
				sb.WriteRune(l.advance()) // }
			}
			continue
		}
		if isBareCont(c) {
			sb.WriteRune(l.advance())
		} else {
			break
		}
	}
	return sb.String()
}

func (l *Lexer) readSimpleString(quote rune) (string, string, error) {
	line, col := l.line, l.col
	l.advance()
	var sb strings.Builder
	for l.pos < len(l.src) {
		c := l.peek(0)
		if c == quote {
			l.advance()
			return sb.String(), string(quote), nil
		}
		if c == '\\' {
			l.advance()
			esc, err := l.readEscape()
			if err != nil {
				return "", "", err
			}
			sb.WriteString(esc)
		} else {
			sb.WriteRune(l.advance())
		}
	}
	return "", "", newError(line, col, "unterminated string")
}

func (l *Lexer) readQuotedString(quote rune) (string, error) {
	s, _, err := l.readSimpleString(quote)
	return s, err
}

func (l *Lexer) readTripleString() (string, error) {
	line, col := l.line, l.col
	for i := 0; i < 3; i++ {
		l.advance()
	}
	var sb strings.Builder
	for l.pos < len(l.src) {
		if l.peek(0) == '"' && l.peek(1) == '"' && l.peek(2) == '"' {
			for i := 0; i < 3; i++ {
				l.advance()
			}
			return sb.String(), nil
		}
		if l.peek(0) == '\\' {
			l.advance()
			esc, err := l.readEscape()
			if err != nil {
				return "", err
			}
			sb.WriteString(esc)
		} else {
			sb.WriteRune(l.advance())
		}
	}
	return "", newError(line, col, "unterminated triple string")
}

func (l *Lexer) readRawString() (string, error) {
	line, col := l.line, l.col
	l.advance()
	var sb strings.Builder
	for l.pos < len(l.src) {
		if l.peek(0) == '`' {
			l.advance()
			return sb.String(), nil
		}
		sb.WriteRune(l.advance())
	}
	return "", newError(line, col, "unterminated raw string")
}

func (l *Lexer) readEscape() (string, error) {
	c := l.peek(0)
	switch c {
	case 'n':
		l.advance()
		return "\n", nil
	case 't':
		l.advance()
		return "\t", nil
	case 'r':
		l.advance()
		return "\r", nil
	case 'b':
		l.advance()
		return "\b", nil
	case 'f':
		l.advance()
		return "\f", nil
	case '"':
		l.advance()
		return `"`, nil
	case '\'':
		l.advance()
		return `'`, nil
	case '\\':
		l.advance()
		return `\`, nil
	case 'u':
		l.advance()
		if l.peek(0) == '{' {
			l.advance()
			var hex strings.Builder
			for l.pos < len(l.src) && l.peek(0) != '}' {
				hex.WriteRune(l.advance())
			}
			if l.pos >= len(l.src) {
				return "", l.error("unterminated \\u{...} escape")
			}
			l.advance()
			cp, err := strconv.ParseInt(hex.String(), 16, 32)
			if err != nil {
				return "", l.error("invalid \\u{...} escape")
			}
			return string(rune(cp)), nil
		}
		var hex strings.Builder
		for i := 0; i < 4; i++ {
			if l.pos >= len(l.src) {
				return "", l.error("truncated \\u escape")
			}
			hex.WriteRune(l.advance())
		}
		cp, err := strconv.ParseInt(hex.String(), 16, 32)
		if err != nil {
			return "", l.error("invalid \\u escape")
		}
		return string(rune(cp)), nil
	}
	return "", l.error("unknown escape '\\" + string(c) + "'")
}

func (l *Lexer) readNumber() (Token, error) {
	line, col := l.line, l.col
	var sb strings.Builder
	if l.peek(0) == '+' || l.peek(0) == '-' {
		sb.WriteRune(l.advance())
	}

	if l.peek(0) == '0' && (l.peek(1) == 'x' || l.peek(1) == 'X') {
		sb.WriteRune(l.advance()) // 0
		sb.WriteRune(l.advance()) // x
		for {
			c := l.peek(0)
			if (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F') || c == '_' {
				sb.WriteRune(l.advance())
			} else {
				break
			}
		}
		text := strings.ReplaceAll(sb.String(), "_", "")
		n, err := strconv.ParseInt(text, 0, 64)
		if err != nil {
			return Token{}, newError(line, col, "invalid hex number '"+text+"'")
		}
		return Token{Kind: TokNumber, IntVal: n, Style: "int", Line: line, Col: col}, nil
	}

	if l.peek(0) == '0' && (l.peek(1) == 'b' || l.peek(1) == 'B') {
		sb.WriteRune(l.advance()) // 0
		sb.WriteRune(l.advance()) // b
		for {
			c := l.peek(0)
			if c == '0' || c == '1' || c == '_' {
				sb.WriteRune(l.advance())
			} else {
				break
			}
		}
		text := strings.ReplaceAll(sb.String(), "_", "")
		n, err := strconv.ParseInt(text, 0, 64)
		if err != nil {
			return Token{}, newError(line, col, "invalid binary number '"+text+"'")
		}
		return Token{Kind: TokNumber, IntVal: n, Style: "int", Line: line, Col: col}, nil
	}

	for {
		c := l.peek(0)
		if (c >= '0' && c <= '9') || c == '_' {
			sb.WriteRune(l.advance())
		} else {
			break
		}
	}

	isFloat := false
	if l.peek(0) == '.' {
		isFloat = true
		sb.WriteRune(l.advance())
		for {
			c := l.peek(0)
			if (c >= '0' && c <= '9') || c == '_' {
				sb.WriteRune(l.advance())
			} else {
				break
			}
		}
	}
	if l.peek(0) == 'e' || l.peek(0) == 'E' {
		isFloat = true
		sb.WriteRune(l.advance())
		if l.peek(0) == '+' || l.peek(0) == '-' {
			sb.WriteRune(l.advance())
		}
		if l.peek(0) < '0' || l.peek(0) > '9' {
			return Token{}, newError(line, col, "expected exponent digits")
		}
		for {
			c := l.peek(0)
			if c >= '0' && c <= '9' {
				sb.WriteRune(l.advance())
			} else {
				break
			}
		}
	}

	text := strings.ReplaceAll(sb.String(), "_", "")
	if isFloat {
		f, err := strconv.ParseFloat(text, 64)
		if err != nil {
			return Token{}, newError(line, col, "invalid number '"+text+"'")
		}
		return Token{Kind: TokNumber, FltVal: f, Style: "float", Line: line, Col: col}, nil
	}
	n, err := strconv.ParseInt(text, 10, 64)
	if err != nil {
		return Token{}, newError(line, col, "invalid number '"+text+"'")
	}
	return Token{Kind: TokNumber, IntVal: n, Style: "int", Line: line, Col: col}, nil
}