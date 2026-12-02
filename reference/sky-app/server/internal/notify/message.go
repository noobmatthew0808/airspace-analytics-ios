// Package notify formats alerts and pushes them to the app's devices.
package notify

// Message is one notification for the devices of a sync key.
type Message struct {
	Title    string
	Message  string
	Priority int // 2 low, 3 default, 4 high
	// SequenceID ties messages together: a later message with the same id replaces the
	// notification on the phone, and Delete removes it.
	SequenceID string

	Owner  string // the sync key (its hash) whose devices get it
	Hex    string
	Type   string // ICAO type code, for the app's icon
	RuleID string
	State  string // live or gone

	AlertIDs []int64 // history rows this message delivers
	Summary  bool    // a rate-limit summary of held-back alerts
	Delete   bool    // delete notification SequenceID instead of showing one
	Update   bool    // replaces an earlier notification (logged at debug level)
}
