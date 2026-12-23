// Go/errors.go
package kiln

import "fmt"

type KilnError struct {
	Line int
	Col  int
	Msg  string
}

func (e *KilnError) Error() string {
	return fmt.Sprintf("line %d, col %d: %s", e.Line, e.Col, e.Msg)
}

func newError(line, col int, msg string) *KilnError {
	return &KilnError{Line: line, Col: col, Msg: msg}
}