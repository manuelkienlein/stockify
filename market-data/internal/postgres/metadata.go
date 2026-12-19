package postgres

import (
	"context"
	"database/sql"
	"errors"
	"fmt"

	"stockify/market-data/internal/market"
)

// SaveMetadata is the only provider write path into the catalog. Lock current
// values before merging so a second share class sees the same issuer data.
func (s *Store) SaveMetadata(ctx context.Context, isin string, p market.Profile, mode string) (int, error) {
	tx, err := s.BeginTx(ctx, nil)
	if err != nil {
		return 0, err
	}
	defer tx.Rollback()
	var id, issuer int64
	var current market.Profile
	err = tx.QueryRowContext(ctx, `SELECT id,coalesce(organization_id,0),name,coalesce(country_code,''),coalesce(sector_code,'')
 FROM instrument WHERE isin=$1 AND kind='STOCK' FOR UPDATE`, isin).Scan(&id, &issuer, &current.Name, &current.CountryCode, &current.SectorCode)
	if err != nil {
		return 0, err
	}
	originalIssuer := issuer
	if err := p.Organization.Normalize(); err != nil {
		return 0, err
	}
	if p.Organization.Name != "" {
		if issuer == 0 {
			err = tx.QueryRowContext(ctx, `SELECT id FROM organization WHERE sec_cik=$1 OR name=$2
   ORDER BY (sec_cik=$1) DESC NULLS LAST LIMIT 1`, p.Organization.SECCIK, p.Organization.Name).Scan(&issuer)
			if err != nil && !errors.Is(err, sql.ErrNoRows) {
				return 0, err
			}
		}
		if issuer != 0 {
			if err := tx.QueryRowContext(ctx, "SELECT "+organizationColumns+" FROM organization o WHERE id=$1 FOR UPDATE", issuer).Scan(organizationFields(&current.Organization)...); err != nil {
				return 0, err
			}
		}
	}
	merged, err := current.Merge(p, mode)
	if err != nil {
		return 0, fmt.Errorf("metadata for %s: %w", isin, err)
	}
	changes := 0
	if merged.Organization != current.Organization {
		issuer, err = writeOrganization(ctx, tx, issuer, merged.Organization)
		if err != nil {
			return 0, err
		}
		changes++
	}
	if issuer != originalIssuer || current.Name != merged.Name || current.CountryCode != merged.CountryCode || current.SectorCode != merged.SectorCode {
		if _, err = tx.ExecContext(ctx, `UPDATE instrument SET name=$2,country_code=nullif($3,''),sector_code=nullif($4,''),
  organization_id=nullif($5::bigint,0) WHERE id=$1`, id, merged.Name, merged.CountryCode, merged.SectorCode, issuer); err != nil {
			return 0, err
		}
		changes++
	}
	return changes, tx.Commit()
}
