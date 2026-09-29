-- The unprintable border the agent reports with a printer's media (IPP `media-*-margin`), as
-- `{"top_mm", "bottom_mm", "left_mm", "right_mm"}`; null when the agent did not say, and the
-- renderer then assumes a default for the width. Additive: nothing reads it before this release.
alter table printers add column media_margins jsonb;
