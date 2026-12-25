//! One user's digest: what is due, grouped by inventory, and the three shapes it goes out in.

use serde::Serialize;
use serde_json::{Value, json};
use time::Date;
use uuid::Uuid;

/// A warranty ending inside the user's window.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct WarrantyLine {
    pub inventory_id: Uuid,
    pub inventory: String,
    pub item_id: Uuid,
    pub item: String,
    #[serde(with = "crate::validate::iso_date")]
    pub warranty_until: Date,
}

/// A maintenance task whose date has come.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct MaintenanceLine {
    pub inventory_id: Uuid,
    pub inventory: String,
    pub item_id: Uuid,
    pub item: String,
    pub task_id: Uuid,
    pub title: String,
    #[serde(with = "crate::validate::iso_date")]
    pub next_due: Date,
}

#[derive(Debug, Clone, PartialEq, Eq, Default)]
pub struct Digest {
    pub warranty: Vec<WarrantyLine>,
    pub maintenance: Vec<MaintenanceLine>,
}

/// ntfy refuses a message body over 4096 bytes; the text is cut well before it.
pub const TEXT_MAX: usize = 3500;

impl Digest {
    pub fn is_empty(&self) -> bool {
        self.warranty.is_empty() && self.maintenance.is_empty()
    }

    pub fn len(&self) -> usize {
        self.warranty.len() + self.maintenance.len()
    }

    pub fn title(&self) -> String {
        match (self.warranty.len(), self.maintenance.len()) {
            (0, m) => format!("{m} maintenance task{} due", plural(m)),
            (w, 0) => format!(
                "{w} warrant{} ending soon",
                if w == 1 { "y" } else { "ies" }
            ),
            (w, m) => format!(
                "{w} warrant{} ending, {m} task{} due",
                if w == 1 { "y" } else { "ies" },
                plural(m)
            ),
        }
    }

    /// The plain text every channel but the webhook carries: one block per inventory, inventories
    /// by name, inside each the warranties first and then the tasks, each by date. `ui` is the
    /// public UI base; with it, each line ends with a link to the item.
    pub fn text(&self, ui: Option<&str>) -> String {
        let mut inventories: Vec<(&str, Uuid)> = self
            .warranty
            .iter()
            .map(|w| (w.inventory.as_str(), w.inventory_id))
            .chain(
                self.maintenance
                    .iter()
                    .map(|m| (m.inventory.as_str(), m.inventory_id)),
            )
            .collect();
        inventories.sort();
        inventories.dedup();
        let link = |inv: Uuid, item: Uuid| match ui {
            Some(base) => format!("\n    {base}/inv/{inv}/items/{item}"),
            None => String::new(),
        };
        let mut out = String::new();
        for (name, inv) in inventories {
            if !out.is_empty() {
                out.push('\n');
            }
            out.push_str(name);
            out.push('\n');
            let mut warranty: Vec<&WarrantyLine> = self
                .warranty
                .iter()
                .filter(|w| w.inventory_id == inv)
                .collect();
            warranty.sort_by(|a, b| (a.warranty_until, &a.item).cmp(&(b.warranty_until, &b.item)));
            for w in warranty {
                out.push_str(&format!(
                    "  - {}: warranty ends {}{}\n",
                    w.item,
                    w.warranty_until,
                    link(inv, w.item_id)
                ));
            }
            let mut tasks: Vec<&MaintenanceLine> = self
                .maintenance
                .iter()
                .filter(|m| m.inventory_id == inv)
                .collect();
            tasks.sort_by(|a, b| (a.next_due, &a.title).cmp(&(b.next_due, &b.title)));
            for m in tasks {
                out.push_str(&format!(
                    "  - {}: {} (due {}){}\n",
                    m.item,
                    m.title,
                    m.next_due,
                    link(inv, m.item_id)
                ));
            }
        }
        truncate(out)
    }

    /// The webhook body (spec, "Webhook body").
    pub fn payload(&self, day: Date, test: bool) -> Value {
        json!({
            "event": "taldro.reminders",
            "day": day.to_string(),
            "test": test,
            "warranty": self.warranty,
            "maintenance": self.maintenance,
        })
    }
}

fn plural(n: usize) -> &'static str {
    if n == 1 { "" } else { "s" }
}

fn truncate(text: String) -> String {
    if text.len() <= TEXT_MAX {
        return text;
    }
    let mut cut = TEXT_MAX;
    while !text.is_char_boundary(cut) {
        cut -= 1;
    }
    let cut = text[..cut].rfind('\n').unwrap_or(cut);
    let rest = text[cut..]
        .lines()
        .filter(|l| l.starts_with("  - "))
        .count();
    format!("{}\n  ... and {rest} more\n", &text[..cut])
}

#[cfg(test)]
mod tests {
    use super::*;
    use time::macros::date;

    fn w(inv: u128, inv_name: &str, item: &str, until: Date) -> WarrantyLine {
        WarrantyLine {
            inventory_id: Uuid::from_u128(inv),
            inventory: inv_name.into(),
            item_id: Uuid::from_u128(inv * 100 + item.len() as u128),
            item: item.into(),
            warranty_until: until,
        }
    }

    fn m(inv: u128, inv_name: &str, item: &str, title: &str, due: Date) -> MaintenanceLine {
        MaintenanceLine {
            inventory_id: Uuid::from_u128(inv),
            inventory: inv_name.into(),
            item_id: Uuid::from_u128(inv * 1000),
            item: item.into(),
            task_id: Uuid::from_u128(inv * 7),
            title: title.into(),
            next_due: due,
        }
    }

    /// Mutation: drop the `inventory_id == inv` filter on the warranty lines -> the cellar's
    /// freezer is listed under "Home" too.
    #[test]
    fn lines_are_grouped_by_inventory_and_ordered_by_date() {
        let d = Digest {
            warranty: vec![
                w(2, "Home", "Dishwasher", date!(2027 - 01 - 10)),
                w(1, "Cellar", "Freezer", date!(2027 - 01 - 02)),
                w(2, "Home", "Kettle", date!(2027 - 01 - 01)),
            ],
            maintenance: vec![m(
                2,
                "Home",
                "Hood",
                "Replace filter",
                date!(2026 - 12 - 20),
            )],
        };
        assert_eq!(
            d.text(None),
            "Cellar\n  - Freezer: warranty ends 2027-01-02\n\
             \nHome\n  - Kettle: warranty ends 2027-01-01\n  - Dishwasher: warranty ends 2027-01-10\n  - Hood: Replace filter (due 2026-12-20)\n"
        );
        assert_eq!(d.title(), "3 warranties ending, 1 task due");
        assert_eq!(d.len(), 4);
    }

    #[test]
    fn a_ui_base_adds_a_link_per_line() {
        let d = Digest {
            warranty: vec![w(2, "Home", "Kettle", date!(2027 - 01 - 01))],
            maintenance: vec![],
        };
        let text = d.text(Some("https://ui.test"));
        assert!(
            text.contains("https://ui.test/inv/00000000-0000-0000-0000-000000000002/items/"),
            "{text}"
        );
        assert_eq!(d.title(), "1 warranty ending soon");
    }

    #[test]
    fn a_long_digest_is_cut_with_a_count() {
        let d = Digest {
            warranty: (0..200)
                .map(|i| {
                    w(
                        1,
                        "Home",
                        &format!("Item number {i:03} with a long name"),
                        date!(2027 - 01 - 01),
                    )
                })
                .collect(),
            maintenance: vec![],
        };
        let text = d.text(None);
        assert!(text.len() < TEXT_MAX + 40, "{}", text.len());
        assert!(text.contains("more\n"), "{text}");
    }

    #[test]
    fn the_payload_names_the_event_and_dates_as_iso() {
        let d = Digest {
            warranty: vec![w(2, "Home", "Kettle", date!(2027 - 01 - 01))],
            maintenance: vec![],
        };
        let p = d.payload(date!(2026 - 12 - 25), true);
        assert_eq!(p["event"], "taldro.reminders");
        assert_eq!(p["day"], "2026-12-25");
        assert_eq!(p["test"], true);
        assert_eq!(p["warranty"][0]["warranty_until"], "2027-01-01");
        assert_eq!(p["maintenance"], json!([]));
    }
}
