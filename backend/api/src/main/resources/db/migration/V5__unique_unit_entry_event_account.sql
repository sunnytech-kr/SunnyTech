ALTER TABLE unit_entry
    ADD CONSTRAINT uk_unit_entry_event_account UNIQUE (event_id, account_id);
