-- Item each one was a variant of when it was sold, with its name then. NULL: it was not a variant, or it was sold before the event
-- said so.
ALTER TABLE sale_lines ADD COLUMN parent_id UUID, ADD COLUMN parent_name TEXT;
