-- For the foreign key: deleting any subject looks here for rows naming it, and without an index each delete reads the
-- whole table. In a file of its own because V1_413, which creates the table, may already have run on some databases, and
-- numbered 422_1 because 19.0 already uses V1_423 onwards.
create index abdm_link_request_individual on abdm_link_request (individual_id);
