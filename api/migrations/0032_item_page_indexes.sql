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
-- An inventory with no boxes is all top level, and without this its `parent=root` pages sorted
-- the whole inventory just as the unfiltered pages did.
--
-- `items_inventory_parent_idx` (inventory_id, parent_id) stays although this one has the same
-- leading columns: it is what every inventory's live `item_count` is counted from, index-only,
-- and with no unique `id` in it B-tree deduplication keeps it about a quarter of this one's size
-- -- 43 pages against 158 for 18 871 items, measured. Dropping it doubled that count.
create index items_inventory_parent_id_idx on items (inventory_id, parent_id, id) where deleted_at is null;
