package market

// Import contains one validated file. Preview and commit use the same transaction.
type Import struct {
	Dataset       string
	Instruments   []Subscription
	Organizations []Organization
	Currencies    []Currency
	Prices        []Quote
	Splits        []Split
	Rates         []Rate
	Reports       []Report
}

type ImportResult struct {
	Dataset string `json:"dataset"`
	Rows    int    `json:"rows"`
	Changes int    `json:"changes"`
	Preview bool   `json:"preview"`
}
