package market

import (
	"errors"
	"math/big"
	"regexp"
	"time"
)

// A split belongs to the security, regardless of venue and quote currency.
type Split struct {
	ISIN     string    `json:"isin"`
	ExDate   string    `json:"exDate"`
	NewUnits int32     `json:"newUnits"`
	OldUnits int32     `json:"oldUnits"`
	Source   string    `json:"provider"`
	Updated  time.Time `json:"updatedAt"`
}

var units = regexp.MustCompile(`^[0-9]{1,20}([.][0-9]{1,18})?$`)

// Reduce decimal provider ratios exactly before applying Core's integer limits.
func NewSplit(isin, date, newer, older, source string) (Split, error) {
	if !ValidISIN(isin) {
		return Split{}, errors.New("invalid split ISIN")
	}
	if _, err := Date(date); err != nil {
		return Split{}, err
	}
	invalid := errors.New("expected distinct positive split units fitting a 32-bit ratio")
	if !units.MatchString(newer) || !units.MatchString(older) {
		return Split{}, invalid
	}
	n, validNew := new(big.Rat).SetString(newer)
	d, validOld := new(big.Rat).SetString(older)
	if !validNew || !validOld || n.Sign() == 0 || d.Sign() == 0 || n.Cmp(d) == 0 {
		return Split{}, invalid
	}
	n.Quo(n, d)
	if n.Num().BitLen() > 31 || n.Denom().BitLen() > 31 {
		return Split{}, invalid
	}
	return Split{ISIN: isin, ExDate: date, NewUnits: int32(n.Num().Int64()), OldUnits: int32(n.Denom().Int64()), Source: source}, nil
}
