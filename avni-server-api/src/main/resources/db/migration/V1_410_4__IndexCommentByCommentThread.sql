-- Every update of a comment thread looks up its comments, for the check that sync is disabled on both or neither.
create index comment_comment_thread_id_index on comment (comment_thread_id);
