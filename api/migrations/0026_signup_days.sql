-- Self-service sign-ups per Europe/Berlin day, for TALDRO_SIGNUP_DAILY_CAP (open registration).
--
-- A counter rather than a count of live rows: an account that was created and deleted again the
-- same day still took one of the day's places, so a create-delete loop cannot get around the cap.
-- No personal data: a date and a number. Only `register` writes it, under the registration lock
-- (advisory lock class 1), in the transaction that creates the account, so a refused or rolled
-- back registration takes no place. Invite redemptions and the first account of an empty instance
-- are not counted.
create table signup_days (
    day date primary key,
    homes integer not null default 0
);
