-- Cover the recommendation candidate predicates before fetching program JSON payloads.
CREATE INDEX ix_programs_recommend_candidates
    ON programs (owner_id, catalog_year, catalog_region, catalog_major, catalog_program_code);
