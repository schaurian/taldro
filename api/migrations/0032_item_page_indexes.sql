-- Indexes whose ORDER is a page's order, for `items::queries::list_page` (perf-api, 2026-12-25).
--
-- `GET /items` pages by id. Before this, nothing gave one inventory's items in id order: the
-- primary key is in id order across every inventory, and `items_inventory_parent_idx` is in
-- `parent_id` order. A page therefore either sorted the whole inventory or walked the primary key
-- through other inventories' rows. Measured at 20 000 items: 30-50 ms a page, 1-2 ms after.
--
-- Every item, trashed ones included: the export's pages (`export::model::item_page`) and photos
-- (`next_image`) walk one inventory in id order too, and they read the trash.
create index items_inventory_id_idx on items (inventory_id, id);

-- One level of the tree in id order: the top level (`parent_id is null`) or one box's contents.
-- It covers every use of the two-column index it replaces -- same leading columns, same
-- predicate -- so that one goes, rather than every write to `items` maintaining both. Dropping an
-- index changes no result, so the previous release reads and writes exactly as before.
create index items_inventory_parent_id_idx on items (inventory_id, parent_id, id) where deleted_at is null;
drop index items_inventory_parent_idx;
