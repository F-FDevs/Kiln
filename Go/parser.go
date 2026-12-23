// Go/parser.go
package kiln

type Parser struct {
	tokens []Token
	i      int
}

func NewParser(tokens []Token) *Parser {
	return &Parser{tokens: tokens}
}

func (p *Parser) peek(n int) Token {
	j := p.i + n
	if j >= len(p.tokens) {
		return p.tokens[len(p.tokens)-1]
	}
	return p.tokens[j]
}

func (p *Parser) advance() Token {
	tok := p.tokens[p.i]
	p.i++
	return tok
}

func (p *Parser) expect(kind TokenKind) (Token, error) {
	tok := p.peek(0)
	if tok.Kind != kind {
		return Token{}, newError(tok.Line, tok.Col, "expected "+string(kind)+", got "+string(tok.Kind))
	}
	return p.advance(), nil
}

func (p *Parser) skipSeparators() {
	for p.peek(0).Kind == TokNewline || p.peek(0).Kind == TokComma {
		p.advance()
	}
}

func (p *Parser) takeTrailingComment(leading string) string {
	nxt := p.peek(0)
	if nxt.Kind == TokNewline && nxt.Comment != "" {
		trailing := nxt.Comment
		p.tokens[p.i].Comment = ""
		if leading == "" {
			return trailing
		}
		return leading + "\n" + trailing
	}
	return leading
}

func (p *Parser) ParseDocument() (*Document, error) {
	rootComment := ""
	if p.peek(0).Kind == TokNewline && p.peek(0).Comment != "" {
		rootComment = p.peek(0).Comment
		p.tokens[p.i].Comment = ""
	}
	p.skipSeparators()
	if rootComment == "" && p.peek(0).Comment != "" {
		rootComment = p.peek(0).Comment
		p.tokens[p.i].Comment = ""
	}
	entries, err := p.parseEntriesUntil(TokEOF)
	if err != nil {
		return nil, err
	}
	if err := p.checkDuplicateKeys(entries, "document"); err != nil {
		return nil, err
	}
	return &Document{Entries: entries, Comment: rootComment}, nil
}

func (p *Parser) parseEntriesUntil(end TokenKind) ([]Entry, error) {
	var entries []Entry
	for p.peek(0).Kind != end {
		p.skipSeparators()
		if p.peek(0).Kind == end {
			break
		}
		e, err := p.parseEntry()
		if err != nil {
			return nil, err
		}
		entries = append(entries, e)
	}
	return entries, nil
}

func (p *Parser) parseEntry() (Entry, error) {
	tok := p.peek(0)
	line, col, comment := tok.Line, tok.Col, tok.Comment
	p.advance()

	if tok.Kind == TokInclude {
		comment = p.takeTrailingComment(comment)
		return Entry{
			Key: "", KeyStyle: "bare",
			Value:   &IncludeNode{Path: tok.StrVal, Line: line, Col: col},
			Comment: comment, Line: line, Col: col,
		}, nil
	}

	if tok.Kind != TokWord && tok.Kind != TokString {
		return Entry{}, newError(line, col, "expected key or @include, got "+string(tok.Kind))
	}

	key := tok.StrVal
	style := tok.Style
	if tok.Kind == TokWord {
		style = "bare"
	}

	nxt := p.peek(0)
	if nxt.Kind == TokLBrace || nxt.Kind == TokAnchor {
		var anchor *Token
		if nxt.Kind == TokAnchor {
			a := p.advance()
			anchor = &a
			if p.peek(0).Kind != TokLBrace {
				t := p.peek(0)
				return Entry{}, newError(t.Line, t.Col, "anchored block requires '{' after '&name'")
			}
		}
		if _, err := p.expect(TokLBrace); err != nil {
			return Entry{}, err
		}
		inner, err := p.parseEntriesUntil(TokRBrace)
		if err != nil {
			return Entry{}, err
		}
		if _, err := p.expect(TokRBrace); err != nil {
			return Entry{}, err
		}
		if err := p.checkDuplicateKeys(inner, "block '"+key+"'"); err != nil {
			return Entry{}, err
		}
		obj := &ObjectNode{Entries: inner, Line: line, Col: col}
		var value Node = obj
		if anchor != nil {
			value = &AnchorNode{Name: anchor.StrVal, Value: obj, Line: anchor.Line, Col: anchor.Col}
		}
		comment = p.takeTrailingComment(comment)
		return Entry{Key: key, KeyStyle: style, Value: value, Comment: comment, Line: line, Col: col}, nil
	}

	if _, err := p.expect(TokColon); err != nil {
		return Entry{}, err
	}
	nxt = p.peek(0)
	var value Node
	if nxt.Kind == TokNewline || nxt.Kind == TokEOF || nxt.Kind == TokRBrace ||
		nxt.Kind == TokRBracket || nxt.Kind == TokComma {
		value = &NullNode{Line: line, Col: col}
	} else {
		v, err := p.parseValue()
		if err != nil {
			return Entry{}, err
		}
		value = v
	}
	comment = p.takeTrailingComment(comment)
	return Entry{Key: key, KeyStyle: style, Value: value, Comment: comment, Line: line, Col: col}, nil
}

func (p *Parser) parseValue() (Node, error) {
	tok := p.peek(0)
	line, col := tok.Line, tok.Col
	p.advance()

	switch tok.Kind {
	case TokLBrace:
		inner, err := p.parseEntriesUntil(TokRBrace)
		if err != nil {
			return nil, err
		}
		if _, err := p.expect(TokRBrace); err != nil {
			return nil, err
		}
		if err := p.checkDuplicateKeys(inner, "inline object"); err != nil {
			return nil, err
		}
		return &ObjectNode{Entries: inner, Line: line, Col: col}, nil
	case TokLBracket:
		var items []Node
		for {
			p.skipSeparators()
			if p.peek(0).Kind == TokRBracket {
				break
			}
			item, err := p.parseValue()
			if err != nil {
				return nil, err
			}
			items = append(items, item)
		}
		if _, err := p.expect(TokRBracket); err != nil {
			return nil, err
		}
		return &ArrayNode{Items: items, Line: line, Col: col}, nil
	case TokString:
		return &StringNode{Value: tok.StrVal, Style: tok.Style, Line: line, Col: col}, nil
	case TokNumber:
		if tok.Style == "float" {
			return &FloatNode{Value: tok.FltVal, Line: line, Col: col}, nil
		}
		return &IntNode{Value: tok.IntVal, Line: line, Col: col}, nil
	case TokBool:
		return &BoolNode{Value: tok.BoolVal, Line: line, Col: col}, nil
	case TokNull:
		return &NullNode{Line: line, Col: col}, nil
	case TokAnchor:
		val, err := p.parseValue()
		if err != nil {
			return nil, err
		}
		return &AnchorNode{Name: tok.StrVal, Value: val, Line: line, Col: col}, nil
	case TokRef:
		return &RefNode{Name: tok.StrVal, Line: line, Col: col}, nil
	case TokWord:
		return &StringNode{Value: tok.StrVal, Style: "bare", Line: line, Col: col}, nil
	}
	return nil, newError(line, col, "expected value, got "+string(tok.Kind))
}

func (p *Parser) checkDuplicateKeys(entries []Entry, scope string) error {
	seen := map[string]bool{}
	for _, e := range entries {
		if e.Key == "" {
			continue
		}
		if seen[e.Key] {
			return newError(e.Line, e.Col, "duplicate key '"+e.Key+"' in "+scope)
		}
		seen[e.Key] = true
	}
	return nil
}