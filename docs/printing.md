# Printing labels

taldro prints an item's label the moment you save it, on a label printer next to you. The server
never connects to the printer. A small program, `taldro-print`, runs on a computer next to the
printer, fetches the labels over HTTPS and hands them to CUPS, the printing system every Linux
distribution and macOS already has.

## What you need

- A label printer that CUPS can drive. The families below are the ones this guide covers.
- A computer next to it that stays on. A Raspberry Pi is enough; `taldro-print` is one static
  binary for x86_64 and aarch64 Linux.
- To be an owner of the inventory. Owners set printers up; everybody who may edit items can print.

## Set the printer up in CUPS

Do this once, the normal way, before taldro is involved:

```sh
sudo apt install cups
```

You can then add the printer in CUPS's web interface on `http://localhost:631`, or with `lpadmin`
as shown below. `lpinfo` and `lpadmin` live in `/usr/sbin`, so run them with `sudo`.

### Brother QL (QL-500 … QL-820), over USB

```sh
sudo apt install printer-driver-ptouch
sudo lpinfo -v | grep -i brother          # direct usb://Brother/QL-700?serial=000J1Z190842
sudo lpinfo -m | grep -i 'QL-700'         # ptouch:0/ppd/ptouch-driver/Brother-QL-700-ptouch-ql.ppd …
sudo lpadmin -p QL700 -E \
  -v 'usb://Brother/QL-700?serial=000J1Z190842' \
  -m 'ptouch:0/ppd/ptouch-driver/Brother-QL-700-ptouch-ql.ppd'
```

Use your own printer's URI and driver name from the two `lpinfo` lines. `lpadmin` warns that
"printer drivers are deprecated"; the queue works regardless.

**The QL-700's Editor Lite button** (the one with the green LED) must be **off**, LED dark. With
Editor Lite on, the printer pretends to be a USB stick (`lsusb` shows `04f9:2043` instead of
`04f9:2042`) and CUPS cannot print to it. Press the button until the LED goes out.

taldro reads which roll is loaded from the printer itself (for example "29 mm continuous, read from
the printer"), so you never tell it the size. For that, the agent opens the printer's device node,
`/dev/usb/lp*`, which belongs to the `lp` group; the systemd unit below puts the agent in it.

### Dymo LabelWriter 450 and 4XL, over USB

```sh
sudo apt install printer-driver-dymo
sudo lpinfo -m | grep -i 450              # the driver name
sudo lpadmin -p LW450 -E -v '<uri from lpinfo -v>' -m '<driver name>'
sudo lpadmin -p LW450 -o PageSize=w162h90   # the size that is loaded; w162h90 is 11354, 57 × 32 mm
```

These printers cannot tell which labels are loaded, so the queue's default size is the answer.
taldro shows it as "set in CUPS". Change the default whenever you change the roll.

### Dymo LabelWriter 550, Zebra and other network printers (IPP Everywhere)

A printer that speaks IPP Everywhere ("driverless") needs no driver and reports what is loaded:

```sh
sudo lpadmin -p Labels -E -v 'ipp://<printer address>/ipp/print' -m everywhere
```

The Dymo LabelWriter 550 series over USB has no driver in Debian; install Dymo's Linux driver and
set the page size as for the 450. A Zebra that does not speak IPP Everywhere can use the ZPL driver
CUPS ships, `-m drv:///sample.drv/zebra.ppd`, again with the loaded size as the queue's default.
If a printer tells taldro nothing, the Printers page asks you which labels are loaded.

### Check it

```sh
lp -d QL700 /usr/share/cups/data/testprint
```

prints CUPS's own test page. If that does not come out, taldro's label will not either.

## Install taldro-print

From the release, take `taldro-print-<version>-x86_64-linux` or `taldro-print-<version>-aarch64-linux`
and `taldro-print.service` (it is `print-agent/dist/taldro-print.service` in the repository). Then:

```sh
sudo install -m 0755 taldro-print-*-linux /usr/local/bin/taldro-print
sudo useradd --system --no-create-home --groups lp taldro-print
sudo install -d -o taldro-print -g taldro-print -m 0700 /etc/taldro-print
sudo install -m 0644 taldro-print.service /etc/systemd/system/
sudo systemctl daemon-reload
```

The agent runs as its own user, with `lp` for the printer's device node and nothing else.

## Pair it

In taldro on the web, open the inventory's **Printers** page and press **Add printer**. It shows a
command with a code that works once, for ten minutes. Run it as the service user:

```sh
sudo -u taldro-print taldro-print --config /etc/taldro-print/config.toml \
  pair https://api.taldro.com ABCD2345
sudo systemctl enable --now taldro-print
```

The configuration file is written with mode `0600` and holds the agent's credential. Back on the
Printers page the agent shows as online with every CUPS queue on this computer; press **Use this
printer** next to the one you want. The first printer becomes the inventory's default.

To see what the agent sees:

```sh
sudo -u taldro-print taldro-print --config /etc/taldro-print/config.toml status
```

```
taldro-print v0.18.0, agent 01a0…, server https://api.taldro.com
  QL700 (Brother QL-700 Foomatic/ptouch-ql (recommended)): Some((Media { width_mm: 29.0, length_mm: None, kind: Continuous, margins: Some(Margins { top_mm: 2.96, bottom_mm: 2.96, left_mm: 1.52, right_mm: 1.52 }) }, Printer))
The server accepts this agent.
```

`Printer` at the end means the size was read from the printer, `Cups` that it is the queue's
default, and `None` that nobody has said; then choose the labels on the Printers page.

The agent also reports where the printer cannot print, as CUPS knows it from the driver (a QL-700
leaves about 1.5 mm at each side of the roll and 3 mm at each end), and taldro keeps the label
inside that border. If a label comes out clipped anyway, the driver's margins are wrong for your
printer; `lpoptions -p QL700 -l` and the PPD's `HWMargins` line show what CUPS was told.

## Docker instead

The image carries only the agent; CUPS stays on the host.

```sh
sudo mkdir -p /etc/taldro-print
docker run --rm --network host -v /etc/taldro-print:/etc/taldro-print \
  ghcr.io/schaurian/taldro-print:v<version> pair https://api.taldro.com ABCD2345
docker run -d --name taldro-print --restart unless-stopped --network host \
  -v /etc/taldro-print:/etc/taldro-print \
  ghcr.io/schaurian/taldro-print:v<version>
```

For a Brother QL, add `--device /dev/usb/lp0` (the node `ls /dev/usb` shows) so the agent can read
the loaded roll.

## What goes over the wire

Only outgoing HTTPS, from the agent to the API address. No port is opened on the computer next to
the printer, and the server never reaches into your network. A job carries the label as a PDF and
the size it was drawn for: the QR code's link, the item's number and its name. Nothing else about
the item leaves the server, and the server deletes the PDF once the label is printed.

## When a label does not come out

- The item says **Waiting for QL700**: the agent is offline. Check
  `systemctl status taldro-print` and `journalctl -u taldro-print`. Waiting labels never expire;
  they print when the agent is back, or you cancel them on the Printers page.
- The item says **Label not printed:** and a reason: that is CUPS's reason (for example the printer
  is out of labels, or offline). `lpstat -p QL700 -l` shows the same from the command line.
- Somebody loads another roll between the save and the print: taldro redraws the label for the new
  size and prints it. After three changes in a row it gives up with **Label not printed: the labels
  kept changing**.
- The agent stops with exit code 2: it was removed on the Printers page (**Remove agent**).
  systemd does not restart it; pair it again with a new code.
- A Brother QL that CUPS cannot find: Editor Lite is on (see above).

## Self-hosted

The pairing command names the API's address, which the server only knows if you tell it. Set
`TALDRO_PUBLIC_API_URL` in `.env` to the address the printer's computer reaches the API on: with
the `tls` profile, `https://$TALDRO_API_HOST`; without, `http://<this machine>:$TALDRO_API_PORT`.
Unset, the Printers page shows `<api url>` in the command and you fill it in yourself.

The agent refuses a plain `http://` address, because its credential would cross the network
unencrypted, unless the API runs on the printer's computer itself (`localhost`, `127.0.0.1`,
`[::1]`). On a network you trust, add `--insecure` to the pairing command:
`taldro-print pair --insecure http://<this machine>:$TALDRO_API_PORT <code>`. The agent records
it in its config, so `taldro-print run` needs nothing more.
