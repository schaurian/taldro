//! Which `/dev/usb/lpN` a CUPS `usb://` queue prints to (plan, decided question 19).

use std::path::{Path, PathBuf};

const BROTHER: &str = "04f9";

pub fn serial_of_uri(uri: &str) -> Option<&str> {
    let (_, rest) = uri.split_once("serial=")?;
    Some(rest.split('&').next().unwrap_or(rest))
}

fn serial_matches(on_device: &str, in_uri: &str) -> bool {
    on_device.trim() == in_uri.trim()
}

fn read(p: PathBuf) -> Option<String> {
    std::fs::read_to_string(p).ok().map(|s| s.trim().to_owned())
}

/// The `/dev/usb/lpN` of the Brother printer a `usb://` URI names: by its serial, or -- when the
/// URI has none -- the only Brother node there is.
pub fn find_node(sys_root: &Path, dev_root: &Path, uri: &str) -> Option<PathBuf> {
    if !uri.starts_with("usb://") {
        return None;
    }
    let mut brothers = Vec::new();
    for entry in std::fs::read_dir(sys_root.join("class/usbmisc"))
        .ok()?
        .flatten()
    {
        let name = entry.file_name().to_string_lossy().into_owned();
        if !name.starts_with("lp") {
            continue;
        }
        // `device` links to the USB interface; its parent is the USB device with the ids.
        let usb = entry.path().join("device/..");
        if read(usb.join("idVendor")).as_deref() != Some(BROTHER) {
            continue;
        }
        brothers.push((name, read(usb.join("serial"))));
    }
    // `read_dir` has no order; the same machine must always pick the same node.
    brothers.sort();
    let pick = match serial_of_uri(uri) {
        Some(s) => brothers
            .into_iter()
            .find(|(_, serial)| serial.as_deref().is_some_and(|d| serial_matches(d, s))),
        None if brothers.len() == 1 => brothers.pop(),
        None => None,
    };
    pick.map(|(name, _)| dev_root.join("usb").join(name))
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::os::unix::fs::symlink;

    fn node(sys: &Path, lp: &str, dev: &str, vendor: &str, serial: Option<&str>) {
        let usb = sys.join("devices/usb1").join(dev);
        let iface = usb.join(format!("{dev}:1.0"));
        std::fs::create_dir_all(&iface).unwrap();
        std::fs::write(usb.join("idVendor"), format!("{vendor}\n")).unwrap();
        if let Some(s) = serial {
            std::fs::write(usb.join("serial"), format!("{s}\n")).unwrap();
        }
        let class = sys.join("class/usbmisc").join(lp);
        std::fs::create_dir_all(&class).unwrap();
        symlink(&iface, class.join("device")).unwrap();
    }

    /// Mutation (MT6): `serial_matches` returning `true` -> the first Brother node wins and the
    /// assertion names lp0 instead of lp1.
    #[test]
    fn the_node_is_the_one_whose_serial_the_uri_names() {
        let root = tempfile::tempdir().unwrap();
        node(root.path(), "lp0", "1-1", "04f9", Some("000A"));
        node(root.path(), "lp1", "1-2", "04f9", Some("000B"));
        let dev = Path::new("/dev");
        assert_eq!(
            find_node(root.path(), dev, "usb://Brother/QL-700?serial=000B"),
            Some(PathBuf::from("/dev/usb/lp1"))
        );
        assert_eq!(
            find_node(root.path(), dev, "usb://Brother/QL-700?serial=000C"),
            None
        );
        assert_eq!(
            find_node(root.path(), dev, "usb://Brother/QL-700"),
            None,
            "two candidates, no serial: none"
        );
        assert_eq!(
            find_node(root.path(), dev, "ipp://printer.local/ipp/print"),
            None
        );
    }

    #[test]
    fn one_brother_node_is_found_without_a_serial() {
        let root = tempfile::tempdir().unwrap();
        node(root.path(), "lp0", "1-1", "0922", Some("dymo"));
        node(root.path(), "lp1", "1-2", "04f9", None);
        assert_eq!(
            find_node(root.path(), Path::new("/dev"), "usb://Brother/QL-700"),
            Some(PathBuf::from("/dev/usb/lp1"))
        );
    }

    #[test]
    fn the_serial_is_read_out_of_the_uri() {
        assert_eq!(
            serial_of_uri("usb://Brother/QL-700?serial=000G0Z123456"),
            Some("000G0Z123456")
        );
        assert_eq!(
            serial_of_uri("usb://Brother/QL-700?serial=X&interface=1"),
            Some("X")
        );
        assert_eq!(serial_of_uri("usb://Brother/QL-700"), None);
    }
}
