-- Repairs spec section 3's invariant 3 -- a trashed item has no live descendant -- wherever an
-- import broke it before 2026-12-23 (sweep #1): an export taken while a box was trashed and
-- restored replayed its contents live inside the trashed box. Purges no longer cascade into such
-- an item (`items::trash::lift_live_children`), but until a purge reaches it, it sits inside a
-- box nobody can open. Lifted to the top level, as a purge would lift it, and left live: it was
-- live in every list for as long as it has existed, so putting it in the trash now would be the
-- surprise. Idempotent, and a no-op on a database that never imported such an archive.
update items c
set parent_id = null
where c.deleted_at is null
  and exists (
    select 1 from items p
    where p.id = c.parent_id and p.deleted_at is not null
  );
