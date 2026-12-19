package postgres

import (
	"context"
	"encoding/json"
	"time"
)

// A new or changed schedule starts now. Removing disabled scopes prevents
// backfilling an intentional pause when the operator re-enables a schedule.
func (s *Store) ConfigureSchedules(ctx context.Context, definitions map[string]string) (map[string]time.Time, error) {
	data, err := json.Marshal(definitions)
	if err != nil {
		return nil, err
	}
	rows, err := s.QueryContext(ctx, `
        WITH removed AS (
            DELETE FROM sync_schedule WHERE NOT ($1::jsonb ? scope)
        )
        INSERT INTO sync_schedule AS old(scope,definition,last_slot)
        SELECT key,value,now() FROM jsonb_each_text($1::jsonb)
        ON CONFLICT(scope) DO UPDATE SET definition=excluded.definition,
            last_slot=CASE WHEN old.definition=excluded.definition THEN old.last_slot ELSE now() END
        RETURNING scope,last_slot`, string(data))
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	slots := make(map[string]time.Time)
	for rows.Next() {
		var scope string
		var slot time.Time
		if err := rows.Scan(&scope, &slot); err != nil {
			return nil, err
		}
		slots[scope] = slot
	}
	return slots, rows.Err()
}
