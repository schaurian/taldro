# Changelog

## [0.25.0](https://github.com/schaurian/taldro/compare/v0.24.1...v0.25.0) (2026-12-27)


### Features

* **api:** harden the openai-compatible provider for local models ([f497027](https://github.com/schaurian/taldro/commit/f497027a466b89136b2b522a697f9b10cd9e1abb))
* **api:** import a Homebox CSV export or a spreadsheet ([a00860f](https://github.com/schaurian/taldro/commit/a00860fc066b454d2df6bc2241dbbe00d6154662))
* **api:** insurance report as PDF and CSV ([93c0a23](https://github.com/schaurian/taldro/commit/93c0a2323cb5d103ba942ad5afce2027da57f361))
* **api:** scheduled backups of every inventory's export archive ([718bd3a](https://github.com/schaurian/taldro/commit/718bd3afcdb06cf250a73de5fa894d7f7daac808))
* **api:** warranty and maintenance reminders over email, ntfy and webhook ([036ec62](https://github.com/schaurian/taldro/commit/036ec6270484fdce6cb2d2bc46ce08e62c3dbec5))
* backups in compose, the chart and the web account page ([282e906](https://github.com/schaurian/taldro/commit/282e906bb44d66cbe8bd07e5365dd33a58e7ac31))
* regenerate clients for the CSV import; file line numbers past blank lines ([0b2654f](https://github.com/schaurian/taldro/commit/0b2654f508be3c16efbf314956b0270db976d238))
* **selfhost:** operator legal links and a meaningful self-built version ([fb9cbb5](https://github.com/schaurian/taldro/commit/fb9cbb503479a2819b7a30ab4edfcbee4480eb48))
* **selfhost:** web and apps link the operator's privacy policy and help address ([dbfc13f](https://github.com/schaurian/taldro/commit/dbfc13f360342334a4b38a038a3be03e0acea8ff))
* **web:** import from Homebox or a spreadsheet, preview then confirm ([5b661e7](https://github.com/schaurian/taldro/commit/5b661e7fdd14215d28f0d9fe1dbd4c364322b750))
* **web:** insurance report links on the overview and a box ([a157dd8](https://github.com/schaurian/taldro/commit/a157dd83c0d9b12c0efdc2ec372bd8ead71e767b))
* **web:** reminders card on the account and on the item ([d293f59](https://github.com/schaurian/taldro/commit/d293f59d7483127564252aa04ddff615961ecb2e))


### Bug Fixes

* **api:** bound the CSV import; hold it out of the fuzzer, fuzz it in a test ([e9635dc](https://github.com/schaurian/taldro/commit/e9635dccc45f73aeb41c6124d5527cd069fe88b4))
* **api:** bound the insurance report (adversary H1-H3, M4-M6, low) ([271926d](https://github.com/schaurian/taldro/commit/271926dc553fd20d0507ae41932c5e531781ecf0))
* **api:** bound what lopdf inflates; consent before a receipt PDF; label NFC and wide rolls; typed lookup links ([cb75734](https://github.com/schaurian/taldro/commit/cb75734a72ccb7e8e3bc78427428c1135f4e6395))
* **api:** clean up clippy lints new in Rust 1.101 ([0d9f911](https://github.com/schaurian/taldro/commit/0d9f911321db97197dcdc52df7457d5bc24aa2a3))
* **api:** cover Unsettable in the stock sweep; pdf unit tests ([4884712](https://github.com/schaurian/taldro/commit/488471293475c00b1e0344afc459bf11a6da9dba))
* **api:** CSV row numbers past blank lines; document the CSV route's errors ([3b4d4f0](https://github.com/schaurian/taldro/commit/3b4d4f064cd203c064e4240fc9a42e9e991e0555))
* **api:** harden import, export, client address, metrics and short text (security review) ([9e4456b](https://github.com/schaurian/taldro/commit/9e4456b5b4a91eca822fb217b68804ab25c2aa52))
* **api:** keep the archive writer's signature; write backups through a borrowed file ([e973fec](https://github.com/schaurian/taldro/commit/e973fecb7360462120a7e7fb46260652b4c10e84))
* **api:** keep the first line's share beside a name on wide rolls; unsettable Number only is its own refusal ([9eb8f59](https://github.com/schaurian/taldro/commit/9eb8f592a53ff8b8e23a0d1713cc578bb1d15f12))
* **api:** name the backup directory in every filesystem error the operator reads ([1a7813e](https://github.com/schaurian/taldro/commit/1a7813e67f1d80661edcaf5a31faa85e8a43ffbe))
* **api:** reasoning test fixture escapes; clippy auto-deref ([b96ea51](https://github.com/schaurian/taldro/commit/b96ea510b0c545923ecdf32844026d6be200f612))
* **api:** reminders migration is 0031; an empty string clears a channel, as documented ([401e8ca](https://github.com/schaurian/taldro/commit/401e8cac55c3a571f7f29663d94677c3a7a802ae))
* **api:** reminders reach only public addresses, survive one account's failure and a panic ([a8b700f](https://github.com/schaurian/taldro/commit/a8b700f76392063f6ef33d98423e61fc838dd8b7))
* **api:** the PDF is binary in the document ([877531c](https://github.com/schaurian/taldro/commit/877531c79231bcb74869deaab8673a192f6830ec))
* **api:** the report documents its CSV content type ([7b77ee9](https://github.com/schaurian/taldro/commit/7b77ee9310525940442998e85221a0cd139be315))
* **app:** a restored camera-first draft opens on the form ([97a465e](https://github.com/schaurian/taldro/commit/97a465e371fb5dcba7310624ca1978a874f35e58))
* **app:** quick Add names the box it files into ([dac186a](https://github.com/schaurian/taldro/commit/dac186a6fd11947d93d697b774ed0a3182432f25))
* **app:** sweep 2 — no unchosen parent, visible Add, search room, saved draft words ([10cf190](https://github.com/schaurian/taldro/commit/10cf190911125516c917c3a6e310b808d8afc498))
* **app:** sweep 2 — unchosen parent, hidden Add, search room, saved draft words, settings keys ([3139d95](https://github.com/schaurian/taldro/commit/3139d95ded3ffad80c50ce258a0c14f03ec9381d))
* **backup:** address the adversary's findings on [#244](https://github.com/schaurian/taldro/issues/244) ([dac1557](https://github.com/schaurian/taldro/commit/dac1557575697dabd1982ceb1fe98439b9ad16b2))
* **deps:** update camerax to v1.7.0 ([9730258](https://github.com/schaurian/taldro/commit/9730258683931e5a7d7840e584509c587411f2bb))
* **deps:** update coil to v3.7.0 ([9e79b02](https://github.com/schaurian/taldro/commit/9e79b02983b619839b76cf3457b7a833ca117001))
* **deps:** update dependency androidx.activity:activity-compose to v1.13.1 ([54bfa39](https://github.com/schaurian/taldro/commit/54bfa396fe8d66f61194b4558d7f770ddaf0f465))
* **deps:** update dependency androidx.concurrent:concurrent-futures-ktx to v1.3.0 ([0ee5064](https://github.com/schaurian/taldro/commit/0ee506400042cf385668aaedd4ad252fc0c05eda))
* **deps:** update dependency com.google.zxing:core to v3.6.0 ([74edd1f](https://github.com/schaurian/taldro/commit/74edd1f6cc9051072713801dec154fdac3c6c4a0))
* **deps:** update web dependencies ([e283293](https://github.com/schaurian/taldro/commit/e2832939a5c41b29ff9a27baa40970502f424bc6))
* **print-agent, app:** CUPS-down jobs wait, 404 backs off, heartbeat while printing; one NFC rule on both phones ([422e498](https://github.com/schaurian/taldro/commit/422e498ed95fb03c7df58cff8f18d69bd0611705))
* **print-agent, app:** CUPS-down jobs wait, 404 backs off, heartbeat while printing; one NFC rule on both phones ([0c73bc6](https://github.com/schaurian/taldro/commit/0c73bc66afdb6d834ac71ff9ab2496c3382bbf38))
* rustfmt the backup sweep line and give the a11y script a /server/backup fixture ([8b98eeb](https://github.com/schaurian/taldro/commit/8b98eeb8e2d6ce9b7b4d36c648ad1d94b571b106))
* **selfhost:** AI link as a prop, TALDRO_PRIVACY_AI_URL outside the TALDRO_AI_ namespace ([0b9fcdb](https://github.com/schaurian/taldro/commit/0b9fcdb47097fbc3df7a05a46a3b7cb8d7fc6cbf))
* **ui:** regenerate the web schema after the deps-batch merge ([353cc5c](https://github.com/schaurian/taldro/commit/353cc5c84f6d27a88c3e1de8d94704c69ca51804))
* **ui:** reminder next due follows the interval; reminder dates use the page's formatter ([406f1b7](https://github.com/schaurian/taldro/commit/406f1b7610b35dd907ab20fc3ed4142c5354a5ec))
* **web:** a virtual list is full height before its first rows, so Back restores onto it ([55d2034](https://github.com/schaurian/taldro/commit/55d2034e95e230ad358af324620a9df61e6eecc5))
* **web:** full list height on the virtual list's first render; padding owned by style ([cf49874](https://github.com/schaurian/taldro/commit/cf4987465cf81819a0d20afe49e525de1304a93d))
* **web:** keep focus through pending and edit states; drawer, export, sign-in and new-item fixes ([f7c1e1d](https://github.com/schaurian/taldro/commit/f7c1e1d1b93b5fb416cdc465fc8488f8d8b9c1a0))
* **web:** keep focus through pending buttons, edit and failed saves; drawer, export and copy fixes ([fe98623](https://github.com/schaurian/taldro/commit/fe98623e76bcb94e361b39b77310f9f1fa443ae6))
* **web:** lazyPage returns a function component ([34b374a](https://github.com/schaurian/taldro/commit/34b374ae9438741d6f5afb6b778b175dd08b93a2))
* **web:** load server capabilities with the session; compact the verification banner ([a520c9b](https://github.com/schaurian/taldro/commit/a520c9bb9a7919eb9c2b220ac4f68db3c501acaf))
* **web:** More menu passes axe (contrast, no divider); spinner colour without a palette name ([a3e8ec5](https://github.com/schaurian/taldro/commit/a3e8ec5ab4ce2fbd6c616ea78b2155acde6b89a4))
* **web:** one list element across the virtual threshold, so focus survives page two ([b258bb1](https://github.com/schaurian/taldro/commit/b258bb1d82496ea5a218e6941bf9c7be65bdf157))
* **web:** phone More is a disclosure panel, not a Mantine Menu (axe aria-required-children) ([b839b84](https://github.com/schaurian/taldro/commit/b839b842d58e2a26df25c1e78cf200dd97111856))
* **web:** the drawer takes every Tab step, so the burger leads into it ([ef89feb](https://github.com/schaurian/taldro/commit/ef89febd52ecaefb42bd83286f97124f9eae50a0))
* **web:** the guard's /server warm-up does not retry ([30b61c0](https://github.com/schaurian/taldro/commit/30b61c092edf2f69398d2ec2eda737680782197d))


### Performance

* **api:** keep the two-column parent index for item counts ([a5cf7dd](https://github.com/schaurian/taldro/commit/a5cf7dd1f7986c214a6c13e729e7b8e9ac4b2071))
* **api:** keyset list pages, one tag lookup per search, fewer import round trips ([0ff7b34](https://github.com/schaurian/taldro/commit/0ff7b34311607d9f481e1161ff05ac37e79c824d))
* **api:** page lists by keyset, match search tags once, trim import round trips ([301259d](https://github.com/schaurian/taldro/commit/301259d2066f148d6f3be02a1dd6d6c0e3ea535c))
* **web:** split trash, people, invites and settings too; fix the list ref type ([7885b49](https://github.com/schaurian/taldro/commit/7885b49120b1afe0c210dd1c51f9cf9f3b7e89a0))
* **web:** virtualise long item lists, restore scroll on Back, split rare routes, drop public source maps ([a1c50ea](https://github.com/schaurian/taldro/commit/a1c50eace73acb994e0b9726494f757fc9a68d6a))
* **web:** virtualise long item lists, restore scroll on Back, split rare screens, stop serving source maps ([55797a2](https://github.com/schaurian/taldro/commit/55797a2d1275c20c831f861c67cc74d5b2c3af62))


### Refactoring

* **app:** keep HomeScreen under detekt's complexity bar ([867c175](https://github.com/schaurian/taldro/commit/867c1757b516375195e1229bfa3b82f64ca3292e))


### Build

* **app:** pin detekt's jvmTarget to 17 for JDK 25 ([6020dda](https://github.com/schaurian/taldro/commit/6020ddaf6b97b58c608a68b25a46c5cc13abef1b))
* **web:** add @tanstack/react-virtual 3.14.34 ([c334477](https://github.com/schaurian/taldro/commit/c3344776187211d560d5bf219290cfb58825e8a6))

## [0.24.1](https://github.com/schaurian/taldro/compare/v0.24.0...v0.24.1) (2026-12-23)


### Bug Fixes

* **api:** seven bugs from the 2026-12-23 sweep (trash invariant, counter, export snapshot, warranty, cooldown, invisible text, empty purchase) ([7bf8851](https://github.com/schaurian/taldro/commit/7bf885149d348863b57c67827c76b1e659a9a25e))
* **app:** keep the invite note within ktlint's 120 columns ([dd0c3ec](https://github.com/schaurian/taldro/commit/dd0c3ecef4605ff941aae9f980a5f237f97e62fc))
* **selfhost:** the quickstart works for a stranger ([a4af3c1](https://github.com/schaurian/taldro/commit/a4af3c1efc15e76dc41590e8415c23cd8e031293))
* **web:** styled not-found inside the signed-in shell; truthful new-item photo note ([952e4e7](https://github.com/schaurian/taldro/commit/952e4e768a5f73b1275eab5a79798f00b48f16e1))

## [0.24.0](https://github.com/schaurian/taldro/compare/v0.23.3...v0.24.0) (2026-12-22)


### ⚠ BREAKING CHANGES

* **app:** remove the plan screen, plan copy, plan refusals and the plan e2e flow
* **web:** remove the plan page, plan copy and plan refusals
* **api:** remove paid plans

### Features

* **api:** remove paid plans ([c938241](https://github.com/schaurian/taldro/commit/c9382418f4d604b4630448533f4c04c3d8880f4b))
* **app:** remove the plan screen, plan copy, plan refusals and the plan e2e flow ([1b1682e](https://github.com/schaurian/taldro/commit/1b1682e1dbb081208d6ac837380658c7db0650d7))
* **web:** remove the plan page, plan copy and plan refusals ([3a09338](https://github.com/schaurian/taldro/commit/3a09338d078526d5c0d028762edab331d4f96d6d))


### Bug Fixes

* **api:** keep ring for the mailbox HMAC ([a09fef0](https://github.com/schaurian/taldro/commit/a09fef0c2e3cf0695e62ef3bfc8d74988999a953))
* **api:** TALDRO_AI_ACTIONS_PER_MIN knob so the fuzz stack stops tripping the action brake ([fe0060a](https://github.com/schaurian/taldro/commit/fe0060a21ca6ade6b0ffd78727b88d723085b804))
* **app:** the find surface has no refusal slot; ktlint ([aca72a0](https://github.com/schaurian/taldro/commit/aca72a0d4d2d510194e9f8d7e6994b1bb9209d49))

## [0.23.3](https://github.com/schaurian/taldro/compare/v0.23.2...v0.23.3) (2026-12-21)


### Bug Fixes

* **print-agent:** link aarch64 under rust 1.100 with cargo-zigbuild 0.25.1 ([9224622](https://github.com/schaurian/taldro/commit/9224622114e7ff14c800ae24c7178659f480305f))
* **release:** print-agent aarch64 link under rust 1.100; dry-run dispatch for release jobs ([9c48d88](https://github.com/schaurian/taldro/commit/9c48d88cba1c5bac01507cda96fe18aa3c4f4b7f))

## [0.23.2](https://github.com/schaurian/taldro/compare/v0.23.1...v0.23.2) (2026-12-21)


### Bug Fixes

* **deps:** migrate the rust crates of [#125](https://github.com/schaurian/taldro/issues/125) and sqlx-cli 0.9 ([#129](https://github.com/schaurian/taldro/issues/129)) ([daee976](https://github.com/schaurian/taldro/commit/daee9761822dfcbda04aa856b97bd6f21e9feccb))
* **deps:** migrate the rust crates of [#125](https://github.com/schaurian/taldro/issues/125) and sqlx-cli 0.9 ([#129](https://github.com/schaurian/taldro/issues/129)) ([7092df6](https://github.com/schaurian/taldro/commit/7092df65bd370372b7f53c235f4b09a711fba805))
* **fuzz:** keep max_response_time at the 10 s --checks all ran it at ([93db8f4](https://github.com/schaurian/taldro/commit/93db8f47cd8e17c979a9943c090697e945ae7d0e))
* **fuzz:** make the print_item check holdout effective ([0738e86](https://github.com/schaurian/taldro/commit/0738e8695a0335e896c62c1b923fea739156f15c))
* **fuzz:** make the print_item check holdout effective (main api-fuzz red) ([ae8c710](https://github.com/schaurian/taldro/commit/ae8c710287f642e78bc2003afdda5a3d9ea930eb))

## [0.23.1](https://github.com/schaurian/taldro/compare/v0.23.0...v0.23.1) (2026-12-20)


### Bug Fixes

* **deps:** update rust crate toml to v1 ([#178](https://github.com/schaurian/taldro/issues/178)) ([d155170](https://github.com/schaurian/taldro/commit/d1551705061469e946fb5109e84f91cd0ea95f0e))

## [0.23.0](https://github.com/schaurian/taldro/compare/v0.22.0...v0.23.0) (2026-12-15)


### Features

* **api:** an invite carries its link (url) when the server has a public UI URL ([#81](https://github.com/schaurian/taldro/issues/81)) ([81ac40b](https://github.com/schaurian/taldro/commit/81ac40b585cbcd9ad46ed9029dc011d4c577e902))
* **api:** GET /server names the trash and Ask retention days ([#53](https://github.com/schaurian/taldro/issues/53)) ([c5aa340](https://github.com/schaurian/taldro/commit/c5aa340a6f753ec43c0c98aeb3b8598caf81869a))
* **api:** search by meaning has a calibrated floor; a keyboard mash finds nothing ([#60](https://github.com/schaurian/taldro/issues/60)) ([b7d760b](https://github.com/schaurian/taldro/commit/b7d760bcb076f669156756395d5f963d5bb7d264))
* **app,ui:** native invites get the link, Copy link and its QR; Can edit / Can view on invites everywhere ([#105](https://github.com/schaurian/taldro/issues/105)) ([0ad72ff](https://github.com/schaurian/taldro/commit/0ad72fff350b0cd1dd5f1c8195e47d96c1b3c642))
* **app:** Add details opens the full New item form with description; labelled AI draft ([#59](https://github.com/schaurian/taldro/issues/59)) ([b026115](https://github.com/schaurian/taldro/commit/b0261157e1add3b4b93a6675567f8f6a421de44f))
* **app:** Inventory settings and Account are two screens; labels above the fields (review r1 [#19](https://github.com/schaurian/taldro/issues/19)) ([#61](https://github.com/schaurian/taldro/issues/61)) ([f3a76d6](https://github.com/schaurian/taldro/commit/f3a76d678743ceb2ba964548db2b5803f20baff7))
* **app:** iOS file I/O — document picker, exporter, zip, persisted stores, QuickLook ([#9](https://github.com/schaurian/taldro/issues/9)) ([ffd6baa](https://github.com/schaurian/taldro/commit/ffd6baac25bd97545bdbfb29d11286164d9d89f3))
* **app:** item screen footer is Edit plus a More menu, with Take out of box ([#84](https://github.com/schaurian/taldro/issues/84)) ([a838eaa](https://github.com/schaurian/taldro/commit/a838eaaa64518c308c60779e698b2c9149e16512))
* **app:** Look up gets the web's This inventory / All inventories switch ([#110](https://github.com/schaurian/taldro/issues/110)) ([ec87086](https://github.com/schaurian/taldro/commit/ec8708602d39fcf552b5e04b3def7fa37b48934d))
* **app:** open /t/ and /invite/ links in the app on Android and iOS ([#7](https://github.com/schaurian/taldro/issues/7)) ([40fec30](https://github.com/schaurian/taldro/commit/40fec306b9d4cc54c7e2df07c92c734b9110d026))
* **app:** printers screen, the web's printer management ([#11](https://github.com/schaurian/taldro/issues/11)) ([e9df953](https://github.com/schaurian/taldro/commit/e9df9532589f50dd6bf0c82ea0f3ff47931f3957))
* **app:** redesign taldro app, light + dark themes ([#4](https://github.com/schaurian/taldro/issues/4)) ([2feca1c](https://github.com/schaurian/taldro/commit/2feca1cb622b3756b9771c5b790821f89f90e1f9))
* **app:** say who does the AI, accurate permission strings, iOS Scan wording ([#55](https://github.com/schaurian/taldro/issues/55)) ([74a55b0](https://github.com/schaurian/taldro/commit/74a55b0a7205d4d6a9412dfc47c164368d08da2f))
* **ios:** on-device voice input and spoken answers in Ask ([#10](https://github.com/schaurian/taldro/issues/10)) ([10ce81b](https://github.com/schaurian/taldro/commit/10ce81b31f8590780a5c4fbefe377243239de5a4))
* move the web UI to production.taldro.com and staging.taldro.com ([#17](https://github.com/schaurian/taldro/issues/17)) ([781cd1f](https://github.com/schaurian/taldro/commit/781cd1fd5117018e8e319f8e75e3693cebe22740))
* **site:** one brand display face, the app's DejaVu Sans Bold, on taldro.com ([#48](https://github.com/schaurian/taldro/issues/48)) ([de83fb2](https://github.com/schaurian/taldro/commit/de83fb256252291880fb95dee89c1180e2873204))
* **site:** recapture taldro.com screenshots from staging; hero shows the whole web header (review r1 [#1](https://github.com/schaurian/taldro/issues/1)) ([#67](https://github.com/schaurian/taldro/issues/67)) ([4a6e378](https://github.com/schaurian/taldro/commit/4a6e378b03235f5d2750298eb66618cc49bcaf14))
* **site:** redesign taldro.com ([#6](https://github.com/schaurian/taldro/issues/6)) ([eee156d](https://github.com/schaurian/taldro/commit/eee156dc70fdc4184f5e77944679d64d56034902))
* **site:** strictly monochrome landing page ([d812472](https://github.com/schaurian/taldro/commit/d81247251aea4f9abfe29d75acd9487796c91c32))
* **site:** take down the Impressum ([d574f65](https://github.com/schaurian/taldro/commit/d574f653cb6673822b0db69e641941ef2603c63b))
* **site:** taldro.com landing page on GitHub Pages ([#672](https://github.com/schaurian/taldro/issues/672)) ([62463e9](https://github.com/schaurian/taldro/commit/62463e981493faca637aed5599a40a41f3b5fe2d))
* Trash and Ask say the server's own retention days (review r1 [#10](https://github.com/schaurian/taldro/issues/10)) ([#62](https://github.com/schaurian/taldro/issues/62)) ([e36f5fc](https://github.com/schaurian/taldro/commit/e36f5fc324494b0fca5787b357ccdeed4998ac92))
* **ui,app:** align type, spacing and Home polish between web and apps ([#8](https://github.com/schaurian/taldro/issues/8)) ([014150b](https://github.com/schaurian/taldro/commit/014150b9ca80b8d2ca2eb676224c51c68bd6444d))
* **ui:** Add inside and Put things in this on web, Android and iOS ([#66](https://github.com/schaurian/taldro/issues/66)) ([ee38798](https://github.com/schaurian/taldro/commit/ee387980c194ef0d70d154a087857c9ff1b41090))
* **ui:** item detail leads with Edit and a red Trash; native paths keep their root; one segmented scope ([#58](https://github.com/schaurian/taldro/issues/58)) ([a6a4472](https://github.com/schaurian/taldro/commit/a6a44727af0093d545b5866e6f1b95001cd8c3f0))
* **ui:** join an inventory with a code; the list marks the current one ([#91](https://github.com/schaurian/taldro/issues/91)) ([f7783f9](https://github.com/schaurian/taldro/commit/f7783f9cf7eaf529cb525f56c397e6bde7cd31dc))
* **ui:** No items match stands over a softer Close in meaning section; Items opens Everything ([#56](https://github.com/schaurian/taldro/issues/56)) ([8780485](https://github.com/schaurian/taldro/commit/878048587d5fbd5eae5a90d2a466723d6b8cd90d))
* **ui:** photoless items get a kraft placeholder with a box or thing icon ([#57](https://github.com/schaurian/taldro/issues/57)) ([7ae47c4](https://github.com/schaurian/taldro/commit/7ae47c4ef602fbe34c8f3d1e17fa6e1f7606ae54))
* **ui:** redesign taldro web UI, light + dark themes ([#3](https://github.com/schaurian/taldro/issues/3)) ([8930769](https://github.com/schaurian/taldro/commit/8930769fbc054cd0190f897066e595febf66615b))
* **ui:** the item list switches between rows and cards, as on the apps ([#102](https://github.com/schaurian/taldro/issues/102)) ([7d45f5e](https://github.com/schaurian/taldro/commit/7d45f5e9cfdb715901b141fa51cf94d2602b5f4b))
* **ui:** the overview counts and icons of the apps' hub; the nav in its order ([#82](https://github.com/schaurian/taldro/issues/82)) ([73582e6](https://github.com/schaurian/taldro/commit/73582e6ec8143e07ac5d14841358cea2e7df3788))
* **web:** Inventory settings saves only what changed; only owner told why; one overview order (review r1 [#17](https://github.com/schaurian/taldro/issues/17), [#18](https://github.com/schaurian/taldro/issues/18), [#20](https://github.com/schaurian/taldro/issues/20)) ([#51](https://github.com/schaurian/taldro/issues/51)) ([bdf9722](https://github.com/schaurian/taldro/commit/bdf97220bf92c8fa2240519a28d5d1778bcca444))
* **web:** item screen is view first, like the apps ([#40](https://github.com/schaurian/taldro/issues/40)) ([dcaba5d](https://github.com/schaurian/taldro/commit/dcaba5d02bf15a4211674bc8ccdb051bbd4c739f))
* **web:** Look up searches all inventories; account pages keep the sidebar; /login (review r1 [#8](https://github.com/schaurian/taldro/issues/8), [#21](https://github.com/schaurian/taldro/issues/21), P3) ([#50](https://github.com/schaurian/taldro/issues/50)) ([aa0f981](https://github.com/schaurian/taldro/commit/aa0f9811458c4f91d0e7445de8e7f9a0b5b20ec9))
* **web:** one content width, 880 px, on every screen ([#47](https://github.com/schaurian/taldro/issues/47)) ([50c9bf9](https://github.com/schaurian/taldro/commit/50c9bf964d3c2cccaa78c5d0ce3c08535bcb9570))
* **web:** Printers in the inventory nav and on the overview, as on the apps' hub ([#18](https://github.com/schaurian/taldro/issues/18)) ([c98c47d](https://github.com/schaurian/taldro/commit/c98c47d3d36f152e96e34a804ebf048ec7d44c7a))
* **web:** say who does the AI beside every AI control ([#54](https://github.com/schaurian/taldro/issues/54)) ([a0d6c87](https://github.com/schaurian/taldro/commit/a0d6c8725eb7d254fa37edbd96a56eb3b2727cb1))
* **web:** ship DejaVu Sans Bold for headings, as the apps do ([#41](https://github.com/schaurian/taldro/issues/41)) ([3b75042](https://github.com/schaurian/taldro/commit/3b7504287569ded0b28799a763760f6c1aea4d53))
* **web:** whole-card tiles, list header actions, printers empty state, one column rule ([#42](https://github.com/schaurian/taldro/issues/42)) ([080471e](https://github.com/schaurian/taldro/commit/080471e897658f4a76ef7760bea042070340629c))


### Bug Fixes

* **app,ui:** one name for the receipt entry, AI read a receipt; No printers yet. with its full stop ([#92](https://github.com/schaurian/taldro/issues/92)) ([f041c80](https://github.com/schaurian/taldro/commit/f041c80389659ba5c8dde0629aa6e5f5cc1c1d43))
* **app,ui:** People rows put the address on its own line, cut in the middle; a you badge; Remove no heavier than the role ([#90](https://github.com/schaurian/taldro/issues/90)) ([f0758f5](https://github.com/schaurian/taldro/commit/f0758f568f2f3667be0e5a54752fa225407f3a37))
* **app,ui:** the labels sheet's first press reads Make N labels, not Create the tag ([#107](https://github.com/schaurian/taldro/issues/107)) ([41f4706](https://github.com/schaurian/taldro/commit/41f47061e601c4db99e6b584ea64feb7215cefd0))
* **app,ui:** trash rows put Restore under the name and drop the 1000 cap wording ([#94](https://github.com/schaurian/taldro/issues/94)) ([2e38174](https://github.com/schaurian/taldro/commit/2e381743cb1d10575fa8c15e27ab3df8a41822b9))
* **app,web:** sign in says "Your account was deleted." after deleting the account ([#64](https://github.com/schaurian/taldro/issues/64)) ([89932a3](https://github.com/schaurian/taldro/commit/89932a3054e26e54eba8779d65bc111a341d7602))
* **app:** a member row never cuts the join date ([#74](https://github.com/schaurian/taldro/issues/74)) ([d0320ef](https://github.com/schaurian/taldro/commit/d0320eff076812a728057a071bad94cd324767bd))
* **app:** Account's forms read name, email, password like the web ([#89](https://github.com/schaurian/taldro/issues/89)) ([ace4c52](https://github.com/schaurian/taldro/commit/ace4c524080742d5880b006570395c5d1acf93c1))
* **app:** an iPhone is told to tap Scan and hold its top edge; Look up's lead no longer dangles ([#106](https://github.com/schaurian/taldro/issues/106)) ([3154361](https://github.com/schaurian/taldro/commit/3154361e9e4bc17bc1519874c3ab19b0a6ba1785))
* **app:** bundle DejaVu Sans Mono for numbers and tags; rows open with a plain chevron ([#99](https://github.com/schaurian/taldro/issues/99)) ([7aa556e](https://github.com/schaurian/taldro/commit/7aa556e5c13ede52171b501618e29b5ecf0ae93e))
* **app:** final parity pass -- printers confirm in view, Settings opens Printers, iOS copy, Mac job on shared code ([#14](https://github.com/schaurian/taldro/issues/14)) ([814c732](https://github.com/schaurian/taldro/commit/814c732ac97dfaadcbeb5f3f0acacc2920b9e207))
* **app:** Inventories drops the browser's No file chosen., and Refresh is a muted utility, not a second link ([#93](https://github.com/schaurian/taldro/issues/93)) ([e8fa9ca](https://github.com/schaurian/taldro/commit/e8fa9ca585d425233195970ae2669c10bbbf06cf))
* **app:** item breadcrumb no longer opens with a stray separator ([#70](https://github.com/schaurian/taldro/issues/70)) ([25792db](https://github.com/schaurian/taldro/commit/25792db4cb6fc48ce0662b5c30a31d7c0e1711d9))
* **app:** Leave lives on People, as on the web; Inventory settings keeps only Delete ([#108](https://github.com/schaurian/taldro/issues/108)) ([62ddd95](https://github.com/schaurian/taldro/commit/62ddd958f4f5f43db305689c0560074718e3e4e9))
* **app:** no stray IN; titles in the system sans at 600; Sign out is secondary ([#43](https://github.com/schaurian/taldro/issues/43)) ([49a892b](https://github.com/schaurian/taldro/commit/49a892b226f808394297275c6d61836bcc149795))
* **app:** one name per concept; hub Look up in the shared order; Ask example; warranty in years (review r1 [#7](https://github.com/schaurian/taldro/issues/7), [#9](https://github.com/schaurian/taldro/issues/9), [#18](https://github.com/schaurian/taldro/issues/18), [#20](https://github.com/schaurian/taldro/issues/20), P3) ([#52](https://github.com/schaurian/taldro/issues/52)) ([e466cd3](https://github.com/schaurian/taldro/commit/e466cd33b0027f278cdbf08de32b509eecd07c9b))
* **app:** register mode is the register form and one way back ([#83](https://github.com/schaurian/taldro/issues/83)) ([f2abf74](https://github.com/schaurian/taldro/commit/f2abf74e05b20c5390add4919e43479284183bd4))
* **app:** show Forgot password? until the server says it sends no mail ([#104](https://github.com/schaurian/taldro/issues/104)) ([6111ba9](https://github.com/schaurian/taldro/commit/6111ba9a90e1491dd8871ffdeae55f31e5bf81de))
* **app:** the account delete explains itself and its hold is always there ([#85](https://github.com/schaurian/taldro/issues/85)) ([3e55c68](https://github.com/schaurian/taldro/commit/3e55c683cde6626c38b327732463b091a0ed555c))
* **app:** the consent dialog names Account and invites say Can edit ([#88](https://github.com/schaurian/taldro/issues/88)) ([f46b587](https://github.com/schaurian/taldro/commit/f46b5873abfeb06c20cc7dc37208286b50719a12))
* **app:** the default warranty is a dropdown with an outlined Save ([#86](https://github.com/schaurian/taldro/issues/86)) ([d36f798](https://github.com/schaurian/taldro/commit/d36f798cb3271403a13aa69c90735935e70ce3b2))
* **app:** the label's mark prints in one black ink again ([#13](https://github.com/schaurian/taldro/issues/13)) ([e968e30](https://github.com/schaurian/taldro/commit/e968e3018b185de056b3ab9aebf357e15ab21d01))
* **app:** the native trail starts at the inventory and its crumbs look like links ([#100](https://github.com/schaurian/taldro/issues/100)) ([e1bce93](https://github.com/schaurian/taldro/commit/e1bce93a2496431ece1ccfa014a7560aa2aeb1a1))
* **app:** the removal confirm brings the card's bottom into view too, not just its buttons ([#21](https://github.com/schaurian/taldro/issues/21)) ([c161fe9](https://github.com/schaurian/taldro/commit/c161fe9721cde370d70ae4079f93aff9bdcafbed))
* **app:** the resolve sheet pays for a two-level place and a wrapped band ([#75](https://github.com/schaurian/taldro/issues/75)) ([f2afc0c](https://github.com/schaurian/taldro/commit/f2afc0c592315e4525a076875325728601570404))
* **app:** the Server field sits behind Use another server ([#109](https://github.com/schaurian/taldro/issues/109)) ([4e3ff03](https://github.com/schaurian/taldro/commit/4e3ff0363855e4f389fce4eeb400e11c9520bded))
* **app:** the tag sheet for a box drops the stepper, shows the box glyph, says Move… ([#95](https://github.com/schaurian/taldro/issues/95)) ([5284e9b](https://github.com/schaurian/taldro/commit/5284e9b341f46b8639d46e4739c31f19338e8727))
* **app:** wait for the server's answer as long as the deadline, not OkHttp's 10 s ([#71](https://github.com/schaurian/taldro/issues/71)) ([eca1a89](https://github.com/schaurian/taldro/commit/eca1a896fdfbca5b41bc5c4fb435fc9ae03f804f))
* **ci:** nightly mutation runs take up from the last good night, score, and fail loudly ([#68](https://github.com/schaurian/taldro/issues/68)) ([1d6a615](https://github.com/schaurian/taldro/commit/1d6a615a4cd9fd65e7662aa98d22ee2e4085da82))
* **ci:** nightly Stryker reports an overrun as partial and gets four hours ([#28](https://github.com/schaurian/taldro/issues/28)) ([f44aabf](https://github.com/schaurian/taldro/commit/f44aabfcaaa73312fcaa29e72c9844ef8ae81162))
* **deps:** lettre 0.11.26 for RUSTSEC-2026-0665 to 0669 ([#72](https://github.com/schaurian/taldro/issues/72)) ([8310012](https://github.com/schaurian/taldro/commit/8310012875622d65a43c2da8b126dadf132cdeb1))
* **deps:** serde_json 1.0.157 for RUSTSEC-2026-0649 ([#23](https://github.com/schaurian/taldro/issues/23)) ([1197f84](https://github.com/schaurian/taldro/commit/1197f84ee237882bc5b75374030eef327f765e1b))
* **deps:** update rustls-webpki, tokio, url, webpki-roots for RustSec advisories ([#676](https://github.com/schaurian/taldro/issues/676)) ([df46a8a](https://github.com/schaurian/taldro/commit/df46a8aaa7d8f341da7bb2fd4177aed9b71e5768))
* **deps:** utoipa 6, candle 0.11.1 and tokenizers 0.23 for zip 9 (Dependabot zip alerts) ([#33](https://github.com/schaurian/taldro/issues/33)) ([93b0c68](https://github.com/schaurian/taldro/commit/93b0c6838465fd9e5b4a437d601d2a498434ed9f))
* **deps:** vite 7.3.7, cross-spawn 7.1.2, seroval 1.8.6, source-map-js 1.3.0 for Dependabot alerts ([#30](https://github.com/schaurian/taldro/issues/30)) ([01bb41a](https://github.com/schaurian/taldro/commit/01bb41a7e7ab684e7147bf04b231edc978195c99))
* **site:** /impressum redirects to /privacy like /datenschutz ([#25](https://github.com/schaurian/taldro/issues/25)) ([a37952c](https://github.com/schaurian/taldro/commit/a37952cd9cf8892429852372740f7b6182ee00dc))
* **site:** iOS is coming soon, and it comes from the same repository ([#63](https://github.com/schaurian/taldro/issues/63)) ([38f5f8b](https://github.com/schaurian/taldro/commit/38f5f8b831b259443dc15870a04641380334a862))
* **ui:** /scan lands in Look up of the first inventory when none is remembered ([#96](https://github.com/schaurian/taldro/issues/96)) ([93569c4](https://github.com/schaurian/taldro/commit/93569c483243d0f23bbde550a355c6c59c8febb4))
* **ui:** /verify says "Email confirmed" only once it is ([#73](https://github.com/schaurian/taldro/issues/73)) ([8556e14](https://github.com/schaurian/taldro/commit/8556e1404ea447ba8407d0cbbcf65602e121f0d0))
* **ui:** Account reads in the app's order and saves only what changed ([#87](https://github.com/schaurian/taldro/issues/87)) ([daf3f37](https://github.com/schaurian/taldro/commit/daf3f37357b8b45111092b69d9a313908ee78e7e))
* **ui:** Ask's per-row delete is an icon; no empty band above the question ([#79](https://github.com/schaurian/taldro/issues/79)) ([a47f2c1](https://github.com/schaurian/taldro/commit/a47f2c1233fea0090c40e7f7decff44e97b6d5af))
* **ui:** assetlinks.json names the new Android release signing certificate ([#31](https://github.com/schaurian/taldro/issues/31)) ([9613cc3](https://github.com/schaurian/taldro/commit/9613cc345921b6814e7d74746f023d16dfa86582))
* **ui:** item action labels wrap instead of being cut off at 390 px ([#69](https://github.com/schaurian/taldro/issues/69)) ([f27d953](https://github.com/schaurian/taldro/commit/f27d953dfba5a78aeba1043b05f4c840f66629c7))
* **ui:** item actions are one row on a wide screen, Trash at the far end ([#98](https://github.com/schaurian/taldro/issues/98)) ([fcd3dae](https://github.com/schaurian/taldro/commit/fcd3dae99697584eb5ec358445938a3ad5906e64))
* **ui:** one line over the meaning results; the flat search counts items ([#80](https://github.com/schaurian/taldro/issues/80)) ([57fa9c1](https://github.com/schaurian/taldro/commit/57fa9c10e46add6831010088bad1c28716c061e9))
* **ui:** printer badges in title case, as on the apps ([#103](https://github.com/schaurian/taldro/issues/103)) ([4460291](https://github.com/schaurian/taldro/commit/446029194a57dfe89be9ccab2160949e1019ae1b))
* **ui:** the header switcher names the last inventory, or is not drawn ([#101](https://github.com/schaurian/taldro/issues/101)) ([2aa4dfb](https://github.com/schaurian/taldro/commit/2aa4dfb84145da211210f72817f8f5c4a32e75ba))
* **ui:** the receipt's photo advice sits under the picker, in the apps' order ([#97](https://github.com/schaurian/taldro/issues/97)) ([c669b3f](https://github.com/schaurian/taldro/commit/c669b3f056cccb4d44bd2e11bff7ec3af4a1d8f5))
* **web:** no grouping note over an empty trash; sign-in hint names Devices ([#44](https://github.com/schaurian/taldro/issues/44)) ([b4bd137](https://github.com/schaurian/taldro/commit/b4bd137bbe28d301497cc29d738aa635de4680a8))
* **web:** one name per concept and plain words (review r1 [#7](https://github.com/schaurian/taldro/issues/7), [#9](https://github.com/schaurian/taldro/issues/9), P3) ([#49](https://github.com/schaurian/taldro/issues/49)) ([e39d41c](https://github.com/schaurian/taldro/commit/e39d41c188da75fda5e0de98c8a6face091ea782))
* **web:** one-row header; account links in the ☰ drawer on a phone ([#39](https://github.com/schaurian/taldro/issues/39)) ([7250572](https://github.com/schaurian/taldro/commit/7250572381a371477f5ebfe7e4bca076639e527d))
* **web:** the inventory switcher's placeholder fits a phone header ([#45](https://github.com/schaurian/taldro/issues/45)) ([96049c6](https://github.com/schaurian/taldro/commit/96049c6c238e7e3f5b355ac94e588ece2f5804e0))


### Build

* **ui:** cookie 0.18.3 for RUSTSEC-2026-0594 ([#5](https://github.com/schaurian/taldro/issues/5)) ([c79d113](https://github.com/schaurian/taldro/commit/c79d1130f9566add2c663b2a1a24346918c9a29e))

## [0.22.0](https://github.com/schaurian/taldro/compare/v0.21.0...v0.22.0) (2026-10-17)


### Features

* **api:** abuse protection for open registration (blocklist, daily cap, per-network limit) ([#636](https://github.com/schaurian/taldro/issues/636)) ([8db46c1](https://github.com/schaurian/taldro/commit/8db46c1a96a399d69a6ce5bdcd873ff71d00b43f))
* **web:** a not-found page for URLs that match no route ([#645](https://github.com/schaurian/taldro/issues/645)) ([4be4bad](https://github.com/schaurian/taldro/commit/4be4bad5c1be154782acebb3b4ff203dccea77cc))

## [0.21.0](https://github.com/schaurian/taldro/compare/v0.20.1...v0.21.0) (2026-10-17)


### Features

* a panic answers 500 and is counted; error page and Help & feedback mail link ([#635](https://github.com/schaurian/taldro/issues/635)) ([68bf54d](https://github.com/schaurian/taldro/commit/68bf54da42aedfcb0ccd8d8ccefb334b11c2068f))


### Bug Fixes

* **api:** zip 9 for our own use, scoped ignores for RUSTSEC-2026-0367/0368/0369 ([#642](https://github.com/schaurian/taldro/issues/642)) ([75d03a4](https://github.com/schaurian/taldro/commit/75d03a44ef825f53ad9dba75e3874e9334fe6da8))
* **e2e:** the export check accepts export v2 ([#638](https://github.com/schaurian/taldro/issues/638)) ([2248177](https://github.com/schaurian/taldro/commit/22481772c78d41169a704ffd10f8ea3bab130999))

## [0.20.1](https://github.com/schaurian/taldro/compare/v0.20.0...v0.20.1) (2026-10-16)


### Bug Fixes

* **api:** leave receipts out of a viewer's inventory export ([#576](https://github.com/schaurian/taldro/issues/576)) ([f5cd6ee](https://github.com/schaurian/taldro/commit/f5cd6eee8fc4a1070e538db4ff771fcb946352a3))
* the demo invites the AI only when it has one and greys out label printing; rustls 0.23.46 in the print agent ([#633](https://github.com/schaurian/taldro/issues/633)) ([361151b](https://github.com/schaurian/taldro/commit/361151b15f6fe93e8c289a295ded2d95886f3835))

## [0.20.0](https://github.com/schaurian/taldro/compare/v0.19.0...v0.20.0) (2026-10-13)


### Features

* **api:** demo sessions, expiry at 30 minutes and the nightly reset ([#572](https://github.com/schaurian/taldro/issues/572)) ([f1c0261](https://github.com/schaurian/taldro/commit/f1c026163e7e389981725206d7ae7673090f9899))
* **api:** keep AI usage records 12 months, then anonymous monthly totals ([#558](https://github.com/schaurian/taldro/issues/558)) ([cfa7ff5](https://github.com/schaurian/taldro/commit/cfa7ff5912344c47fa56619cd25fa6ba8b12fa18))
* **api:** the demo refuses accounts, tokens, sharing, printing, import, export and receipts ([#563](https://github.com/schaurian/taldro/issues/563)) ([a4a4cdb](https://github.com/schaurian/taldro/commit/a4a4cdb5fa586618ac2e7f2660c8d101d548341c))
* **app,web:** tidewater palette, brand/kraft palettes, tokens instead of literals ([#562](https://github.com/schaurian/taldro/issues/562)) ([7684ad2](https://github.com/schaurian/taldro/commit/7684ad2aa4ce98e4c92bfaf00ef5043a6676835d))
* ask for permission before sending content to the AI provider ([#565](https://github.com/schaurian/taldro/issues/565)) ([f6423df](https://github.com/schaurian/taldro/commit/f6423df876b0a4863be1e4e87aa85fb4689b71d3))
* **ui,app:** link Impressum and privacy policy; robots.txt on the UI host ([#551](https://github.com/schaurian/taldro/issues/551)) ([625c65f](https://github.com/schaurian/taldro/commit/625c65ffdfc07ff9ffada2aac9ba36c8e978bf70))
* **ui:** the demo in the web UI: landing, banner, ended screen, greyed-out controls ([#568](https://github.com/schaurian/taldro/issues/568)) ([1d78f0a](https://github.com/schaurian/taldro/commit/1d78f0adf37da2d89100b6b99eb292068b760b62))

## [0.19.0](https://github.com/schaurian/taldro/compare/v0.18.0...v0.19.0) (2026-10-13)


### Features

* **api:** actions from Ask taldro — propose, confirm, undo ([#460](https://github.com/schaurian/taldro/issues/460) A1) ([#547](https://github.com/schaurian/taldro/issues/547)) ([2369893](https://github.com/schaurian/taldro/commit/2369893dc03c1596e7651abfde5ee77e39a8bdec))
* **api:** AI deadlines follow TALDRO_AI_TIMEOUT, TALDRO_AI_EXTRA_BODY for local models ([#379](https://github.com/schaurian/taldro/issues/379)) ([#528](https://github.com/schaurian/taldro/issues/528)) ([28117ef](https://github.com/schaurian/taldro/commit/28117efc3fc5ffaaae72ae4da44801937f82ad39))
* **api:** demo mode contract ([#561](https://github.com/schaurian/taldro/issues/561)) ([0bb44e0](https://github.com/schaurian/taldro/commit/0bb44e08e769033238fbd7034479e00f39dd76d1))
* **api:** demo template inventories and their copy ([#564](https://github.com/schaurian/taldro/issues/564)) ([406e517](https://github.com/schaurian/taldro/commit/406e517d4c4c2c2db4435a6188db1eae4a504e83))
* **api:** find's absence gate turns a rejected maybe into nothing ([#408](https://github.com/schaurian/taldro/issues/408)) ([#536](https://github.com/schaurian/taldro/issues/536)) ([4341a90](https://github.com/schaurian/taldro/commit/4341a90255eca41945fd61cec30e7c0a86d560ea))
* **api:** receipt intake — purchases, stored receipts, the AI route, export v2 ([#377](https://github.com/schaurian/taldro/issues/377) P2) ([#541](https://github.com/schaurian/taldro/issues/541)) ([dc19e3e](https://github.com/schaurian/taldro/commit/dc19e3ec8bd687b642efdd265479bc77b4d28d5d))
* **api:** receipt intake contract ([#377](https://github.com/schaurian/taldro/issues/377) P1) ([#487](https://github.com/schaurian/taldro/issues/487)) ([c0e3008](https://github.com/schaurian/taldro/commit/c0e30085a77719394a766238ee1efb64e1180fc1))
* **api:** the ask actions contract ([#531](https://github.com/schaurian/taldro/issues/531)) ([d954d72](https://github.com/schaurian/taldro/commit/d954d72f396a482f582b2d29af0e1f87b8d36188))
* **app:** Do it — act on an AI proposal from Ask taldro ([#548](https://github.com/schaurian/taldro/issues/548)) ([24ce023](https://github.com/schaurian/taldro/commit/24ce0235ca7fcb2bb5d10caa5c764c1dbcb4e972))
* **app:** duplicate hints on the draft screen ([#378](https://github.com/schaurian/taldro/issues/378), P4) ([#457](https://github.com/schaurian/taldro/issues/457)) ([bab0fdb](https://github.com/schaurian/taldro/commit/bab0fdbd4fbd74cde6441a9b0bceffd46a5eb397))
* **app:** Home's quick-create suggests where the item goes ([#374](https://github.com/schaurian/taldro/issues/374)) ([#468](https://github.com/schaurian/taldro/issues/468)) ([8833b16](https://github.com/schaurian/taldro/commit/8833b16cf48739adb32baa0a26ecbd07f04553bc))
* **app:** receipt intake on Android, share target included ([#377](https://github.com/schaurian/taldro/issues/377) P4) ([#543](https://github.com/schaurian/taldro/issues/543)) ([7ce6337](https://github.com/schaurian/taldro/commit/7ce6337f84923055f3b358cdee0d5d52968a0696))
* **app:** scan codes with zxing on the device instead of Google ML Kit ([#560](https://github.com/schaurian/taldro/issues/560)) ([50b7d63](https://github.com/schaurian/taldro/commit/50b7d63c14d4eb8a07aa59ce6309b7e706a069ce))
* **eval:** ask actions evaluation gate (E0, [#460](https://github.com/schaurian/taldro/issues/460)) ([#479](https://github.com/schaurian/taldro/issues/479)) ([8ac0100](https://github.com/schaurian/taldro/commit/8ac0100efbdb1039bbea522aa37ba3dee0217411))
* **ui:** Do it — act on an AI proposal from Ask taldro ([#545](https://github.com/schaurian/taldro/issues/545)) ([ddca2ad](https://github.com/schaurian/taldro/commit/ddca2ade159e757a07eb3dcff3d655d2a4a04172))
* **ui:** receipt intake on the web ([#377](https://github.com/schaurian/taldro/issues/377) P3) ([#539](https://github.com/schaurian/taldro/issues/539)) ([6c62f91](https://github.com/schaurian/taldro/commit/6c62f9172b70b58a3e225cbdccc872ef324aedc4))


### Bug Fixes

* **api,app,web:** removed members cannot rejoin on an old invite, viewers see no addresses ([#491](https://github.com/schaurian/taldro/issues/491)) ([3e1640b](https://github.com/schaurian/taldro/commit/3e1640b840d882ea83e6620350de486d28b020d0))
* **api,chart:** strip photo metadata on store, serve /metrics on its own port ([#482](https://github.com/schaurian/taldro/issues/482)) ([99974ce](https://github.com/schaurian/taldro/commit/99974cee2f1dcfeb9b14d23b16ac48bf42ef247f))
* **api:** pairing refuses an empty code before the limiter; fuzz print_item without the availability check ([#540](https://github.com/schaurian/taldro/issues/540)) ([b0920a3](https://github.com/schaurian/taldro/commit/b0920a3e24b78b9bc7bec498357f41dae35cbe71))
* **api:** rate-limit login, expire sessions, /64 mail limits, invite before insert ([#481](https://github.com/schaurian/taldro/issues/481)) ([002cd8e](https://github.com/schaurian/taldro/commit/002cd8e3dca68d3d42a3c3a0af032c0898b681ee))
* **api:** removals survive account deletion; the invite preview refuses a removed member ([#535](https://github.com/schaurian/taldro/issues/535)) ([316ed34](https://github.com/schaurian/taldro/commit/316ed34cdf38a837dc338f3eeb0438a77ec31713))
* **app,web:** remove every in-app hint that plans can be bought ([#557](https://github.com/schaurian/taldro/issues/557)) ([1871ff2](https://github.com/schaurian/taldro/commit/1871ff29c1f90f4802ffedc11909d7ebe4e9714d))
* **app:** accessibility audit — names, targets, headings, live regions, contrast, 200 % text ([#526](https://github.com/schaurian/taldro/issues/526)) ([3ac0208](https://github.com/schaurian/taldro/commit/3ac0208535715802d8ad36067ecccaa9899d6ff7))
* **app:** the iOS test build compiles again ([#546](https://github.com/schaurian/taldro/issues/546)) ([#554](https://github.com/schaurian/taldro/issues/554)) ([b078835](https://github.com/schaurian/taldro/commit/b07883509315074f8178d54b048d159e9e2b2ad3))
* **app:** web parity — labels, send to, print again, sorts, placement fallback ([#529](https://github.com/schaurian/taldro/issues/529)) ([032fd3b](https://github.com/schaurian/taldro/commit/032fd3bdec630d4194e9584a73f09cb591673cba))
* **deps:** update dependency androidx.exifinterface:exifinterface to v1.4.2 ([#505](https://github.com/schaurian/taldro/issues/505)) ([fd2b46d](https://github.com/schaurian/taldro/commit/fd2b46d2538673339f1ea7b777d6189e18ec4eb0))
* **deps:** update dependency com.google.zxing:core to v3.5.4 ([#506](https://github.com/schaurian/taldro/issues/506)) ([90d68f4](https://github.com/schaurian/taldro/commit/90d68f465cc22faa901f9131c128291d03f9e2ef))
* **deps:** update dependency org.jetbrains.androidx.navigation:navigation-compose to v2.9.2 ([#507](https://github.com/schaurian/taldro/issues/507)) ([d4a19d3](https://github.com/schaurian/taldro/commit/d4a19d3e15a849c167982fcfa0ce51754d488aa5))
* **deps:** update dependency org.robolectric:robolectric to v4.17 ([#523](https://github.com/schaurian/taldro/issues/523)) ([455a227](https://github.com/schaurian/taldro/commit/455a227920677734fbb413fe06dc1acbf680d51e))
* **e2e:** import fixture accepts export v2; flows 07 and 25 match 0.19.0 ([#552](https://github.com/schaurian/taldro/issues/552)) ([617092b](https://github.com/schaurian/taldro/commit/617092b192fe4e58132aab32b2222006e374f314))
* **e2e:** iOS flow 19 reaches Item's back at rest before section 3 ([#542](https://github.com/schaurian/taldro/issues/542)) ([16b5562](https://github.com/schaurian/taldro/commit/16b5562d972ec0453cce155d731c0b097a068aaa))
* **e2e:** prune every run's stale e2e-* inventories after 6 h ([#490](https://github.com/schaurian/taldro/issues/490)) ([35b3770](https://github.com/schaurian/taldro/commit/35b3770c7513f9285d10157c8ec0676123606213))
* **e2e:** reset font scale, density and nav mode before every Android run ([#532](https://github.com/schaurian/taldro/issues/532)) ([5389952](https://github.com/schaurian/taldro/commit/538995276abdb1285b67103304aa40d43e109241))
* **e2e:** settle iOS flings fully and re-run flows that lost the simulator driver ([#476](https://github.com/schaurian/taldro/issues/476)) ([c25039e](https://github.com/schaurian/taldro/commit/c25039ea3c15a97791df4e5acf0793b9158b47c9))
* **ios:** print labels, no plan key entry, privacy manifest; Play bundle and chart UI tag ([#533](https://github.com/schaurian/taldro/issues/533)) ([9e74586](https://github.com/schaurian/taldro/commit/9e7458662d4223202add3142e7b113a07ba646b5))
* **web,app:** say what the AI provider keeps instead of claiming nothing is stored ([#474](https://github.com/schaurian/taldro/issues/474)) ([bc6685f](https://github.com/schaurian/taldro/commit/bc6685f95886bac7ef95861faeb761e2f60424ea))
* **web:** accessibility audit, its fixes and a CI step ([#486](https://github.com/schaurian/taldro/issues/486)) ([0b800fc](https://github.com/schaurian/taldro/commit/0b800fcbc8ad0c9325de349b39b0ec7ede72c8ea))
* **web:** new-item-shots answers /printers from fixtures ([#467](https://github.com/schaurian/taldro/issues/467)) ([db40bb1](https://github.com/schaurian/taldro/commit/db40bb1df132c588c5e522a80395701050ea1160))
* **web:** patch dev-only brace-expansion and esbuild advisories ([#489](https://github.com/schaurian/taldro/issues/489)) ([95e7789](https://github.com/schaurian/taldro/commit/95e77894ec4c9ec77509053d66b21fe6c7e6805e))
* **web:** switch thumbs at 3:1 in the dark scheme ([#464](https://github.com/schaurian/taldro/issues/464)) ([affc11e](https://github.com/schaurian/taldro/commit/affc11e39df3866ce0ab6bbed346014bc0fcbed8))


### Performance

* **api:** one forward pass and one statement per duplicate batch ([#475](https://github.com/schaurian/taldro/issues/475)) ([486dbb7](https://github.com/schaurian/taldro/commit/486dbb7a256f13ff272ab03ba7bca6eba3b59bda))

## [0.18.0](https://github.com/schaurian/taldro/compare/v0.17.2...v0.18.0) (2026-10-02)


### Features

* **api:** answer duplicate probes ([#378](https://github.com/schaurian/taldro/issues/378), P2) ([#454](https://github.com/schaurian/taldro/issues/454)) ([f38b13c](https://github.com/schaurian/taldro/commit/f38b13c575f955807d1255749da9363da407d31f))
* **api:** duplicate detection's pure rule and calibrated floor ([#447](https://github.com/schaurian/taldro/issues/447)) ([9ee97cd](https://github.com/schaurian/taldro/commit/9ee97cd8eba3e63a27d3a4fc43711447c40ee9ac))
* **api:** duplicates contract and a relative quantity ([#450](https://github.com/schaurian/taldro/issues/450)) ([6379f4b](https://github.com/schaurian/taldro/commit/6379f4b848597ccb075e868e9028a6ec1da3dffb))
* **api:** label printers -- pairing, agents, jobs, the long-poll and the label renderer ([#434](https://github.com/schaurian/taldro/issues/434)) ([5ae25de](https://github.com/schaurian/taldro/commit/5ae25de25c81d7e12569593c2b4fb92795713d16))
* **api:** the label printers contract -- every route, answering 501 after its check ([#426](https://github.com/schaurian/taldro/issues/426)) ([e471a94](https://github.com/schaurian/taldro/commit/e471a94cecbea6694f95914122c401fbef2b4dbe))
* **app:** Print label in the create forms, the print note, Send to ([#436](https://github.com/schaurian/taldro/issues/436)) ([7b644ac](https://github.com/schaurian/taldro/commit/7b644ac06ed42e8a43ec78c656932088dd68c3a4))
* **eval:** bulk intake calibration set, core and gate (B0, [#376](https://github.com/schaurian/taldro/issues/376)) ([#449](https://github.com/schaurian/taldro/issues/449)) ([cdb9bab](https://github.com/schaurian/taldro/commit/cdb9babe9736d1cc426e8f60f689c9eb78ba1488))
* **eval:** bulk lenient score, truth revision and run 5 ([#376](https://github.com/schaurian/taldro/issues/376)) ([#451](https://github.com/schaurian/taldro/issues/451)) ([3eba31e](https://github.com/schaurian/taldro/commit/3eba31e5501ee002f04ffb9685d89432dc028453))
* **eval:** bulk truth coverage rule, prompt rev. 2, run 6 ([#376](https://github.com/schaurian/taldro/issues/376)) ([#453](https://github.com/schaurian/taldro/issues/453)) ([50e0057](https://github.com/schaurian/taldro/commit/50e00574603de1521357b5173f8e18a9a0360a7f))
* label printers -- the printable area, the hyphen break, docs/printing.md ([#437](https://github.com/schaurian/taldro/issues/437)) ([c12d9bb](https://github.com/schaurian/taldro/commit/c12d9bbae77b914655675a1bf59a8b34742ecc4e))
* **print-agent:** taldro-print -- pairs, reports its CUPS queues and their media, prints each job once ([#433](https://github.com/schaurian/taldro/issues/433)) ([e8aedaf](https://github.com/schaurian/taldro/commit/e8aedafa781b0237c8648b28ad52bf85c0b2d8e5))
* **ui:** duplicate hints on New item ([#378](https://github.com/schaurian/taldro/issues/378), P3) ([#452](https://github.com/schaurian/taldro/issues/452)) ([8a7abee](https://github.com/schaurian/taldro/commit/8a7abee7d17da6455aa474e147bae16a3c357182))
* **ui:** label printers -- the Printers page, Print label on New item, Send to, the notes ([#432](https://github.com/schaurian/taldro/issues/432)) ([126b72f](https://github.com/schaurian/taldro/commit/126b72f255ac426d0fca4ad9f2c2cb39c8ae7b0e))


### Bug Fixes

* **api:** a deleted account reserving under access = all gets 401, not 500 ([#430](https://github.com/schaurian/taldro/issues/430)) ([5eeeb87](https://github.com/schaurian/taldro/commit/5eeeb870b91eee5cbebfc18d88d990a16373af28))
* **e2e:** flow 24 scrolls back up to the plan line before asserting it ([#455](https://github.com/schaurian/taldro/issues/455)) ([511d8d6](https://github.com/schaurian/taldro/commit/511d8d63eeae9201cf18873b06eabb96684d2259))
* **e2e:** wipe a full AVD, wait out slow boots, reach Downloads reliably in flow 23 ([#444](https://github.com/schaurian/taldro/issues/444)) ([b2498a9](https://github.com/schaurian/taldro/commit/b2498a98aa3b15102826bf8e178b748b82956e32))
* **printing:** label printers adversary findings ([#439](https://github.com/schaurian/taldro/issues/439)) ([9b546c2](https://github.com/schaurian/taldro/commit/9b546c2b2e9ae870f012c484dd50f27c2628aea6))
* **web:** AA contrast for filled controls in the dark scheme ([#443](https://github.com/schaurian/taldro/issues/443)) ([0708c28](https://github.com/schaurian/taldro/commit/0708c28e28c39434f26a7e8afead844103df88d0))
* **web:** subtle and light buttons read as the accent in dark mode ([#431](https://github.com/schaurian/taldro/issues/431)) ([196349b](https://github.com/schaurian/taldro/commit/196349b3573c5fc7b3dd45a9977a8ee711483db1))

## [0.17.2](https://github.com/schaurian/taldro/compare/v0.17.1...v0.17.2) (2026-09-28)


### Bug Fixes

* **api:** a Home seat frees monthly on every key, a yearly key's year is capped per key, a deleted account reserving gets 401 ([#424](https://github.com/schaurian/taldro/issues/424)) ([fa3b008](https://github.com/schaurian/taldro/commit/fa3b008c0be8ce582a7fb07652c8be28bec532f2))
* **ci:** cap vitest forks, race-free permit tests, main CI never cancels itself, one runner for nightlies ([#418](https://github.com/schaurian/taldro/issues/418)) ([51500ae](https://github.com/schaurian/taldro/commit/51500ae278a241e62009f47c173af4eebf255f26))
* **web,app:** "an hour ago" runs to two hours, never "1 hours ago" ([#417](https://github.com/schaurian/taldro/issues/417)) ([e935604](https://github.com/schaurian/taldro/commit/e93560450ae3b7b4a9b6edc6a2be16aa17384628))

## [0.17.1](https://github.com/schaurian/taldro/compare/v0.17.0...v0.17.1) (2026-09-28)


### Bug Fixes

* **api:** placement answers typed names — the nearest like's lead, recalibrated ([#414](https://github.com/schaurian/taldro/issues/414)) ([6f65bf5](https://github.com/schaurian/taldro/commit/6f65bf509acec7f6fb9d2c155959904d3544c8aa))

## [0.17.0](https://github.com/schaurian/taldro/compare/v0.16.0...v0.17.0) (2026-09-28)


### Features

* **api:** find by photo names the thing in the inventory's language, floor 0.79 ([#393](https://github.com/schaurian/taldro/issues/393)) ([038c409](https://github.com/schaurian/taldro/commit/038c40963cc344d375374334859ba1e02c24ad5b))
* **api:** the placement contract — POST /inventories/{inv}/placement ([#407](https://github.com/schaurian/taldro/issues/407)) ([e4b86d6](https://github.com/schaurian/taldro/commit/e4b86d69142d31a2cc898be5c02c9868c84d50f3))
* **api:** where does this belong — the box a new item's likes live in ([#412](https://github.com/schaurian/taldro/issues/412)) ([edd5d62](https://github.com/schaurian/taldro/commit/edd5d629bcd1936b1e723e296e97cb52cb8e7828))
* **app:** find by photo — AI photo in Look up, and Create it from this photo ([#373](https://github.com/schaurian/taldro/issues/373)) ([76d263d](https://github.com/schaurian/taldro/commit/76d263d41d5da13deff51075f40eec56ff5276e9))
* **app:** the draft screen says where the item goes — the box its likes live in ([#413](https://github.com/schaurian/taldro/issues/413)) ([f48bde3](https://github.com/schaurian/taldro/commit/f48bde3313c628777c778188424f4562b4312d7f))
* **ui:** New item says where the item goes — the box its likes live in ([#411](https://github.com/schaurian/taldro/issues/411)) ([4e427aa](https://github.com/schaurian/taldro/commit/4e427aabd83728c67d2b2ea819ff87ab1c38b79f))


### Bug Fixes

* **api,app:** measure find's absence (no rule has headroom, [#408](https://github.com/schaurian/taldro/issues/408)); a create leaves no answer behind ([#410](https://github.com/schaurian/taldro/issues/410)) ([b554b43](https://github.com/schaurian/taldro/commit/b554b43857a5fb82381608692cbe842cb65b5175))
* **api:** a Home seat and its allowance outlive the account that spent them ([#382](https://github.com/schaurian/taldro/issues/382)) ([9da55cc](https://github.com/schaurian/taldro/commit/9da55cc161f9e95f316cfe17b6d422e188db7203))
* **api:** a reset or set-password also ends the reset link still in the mail ([#397](https://github.com/schaurian/taldro/issues/397)) ([2f77dc5](https://github.com/schaurian/taldro/commit/2f77dc5debf18297fe5e8c44554e58517b32a6a4))
* **api:** a thief's session can no longer void or mute the owner's reset link ([#389](https://github.com/schaurian/taldro/issues/389)) ([04bbae2](https://github.com/schaurian/taldro/commit/04bbae2ee9619da4fbef1efbabd7e338b38e728c))
* **api:** an export that fails says so, and a stalled reader cannot hold the server ([#394](https://github.com/schaurian/taldro/issues/394)) ([69473b3](https://github.com/schaurian/taldro/commit/69473b3b892b51a84e821add88e227acf09e7829))
* **api:** give the fake-provider transport tests a generous client timeout ([#400](https://github.com/schaurian/taldro/issues/400)) ([01b04a3](https://github.com/schaurian/taldro/commit/01b04a3cf9c6bf89fbcc7a6ac41a7e8274366fd0))
* **api:** make imported items findable and give find its own deadline ([#409](https://github.com/schaurian/taldro/issues/409)) ([abe2066](https://github.com/schaurian/taldro/commit/abe2066e1fe422c0c67b838ff8364088f6c2fc6c))
* **api:** one row-lock order in front of the customer's lock ([#383](https://github.com/schaurian/taldro/issues/383)) ([2e088e0](https://github.com/schaurian/taldro/commit/2e088e0e74f8dda2743f8671bbb090a64df19fbd))
* **app:** a hostile archive cannot crash an import, and a plan refusal stops the photo run ([#392](https://github.com/schaurian/taldro/issues/392)) ([c0a34f2](https://github.com/schaurian/taldro/commit/c0a34f235575ee7919805585d52d38ac93451e7d))
* **app:** exports finish, fail loudly, and never crash ([#399](https://github.com/schaurian/taldro/issues/399)) ([7cdc043](https://github.com/schaurian/taldro/commit/7cdc04332b54b9f8b5ce79a4241bc9f0ef31494a))
* **app:** iOS keeps its session across a restart ([#385](https://github.com/schaurian/taldro/issues/385)) ([875356e](https://github.com/schaurian/taldro/commit/875356ee5182d7db53f4d950172e2e708b380212))
* **app:** the tag field's keyboard has Done ([#387](https://github.com/schaurian/taldro/issues/387)) ([e89ff98](https://github.com/schaurian/taldro/commit/e89ff9839d6489bcac16a4fcf6ffe6b51023ed10))
* **web:** keep the reset link's place on the sign-in page from the first paint ([#384](https://github.com/schaurian/taldro/issues/384)) ([deac8f3](https://github.com/schaurian/taldro/commit/deac8f37c9974ea8f79efc534d75dc494663fd6e))
* **web:** labels mint on request and cost one GET each; tag menu, trashed label, viewer create ([#390](https://github.com/schaurian/taldro/issues/390)) ([82ad0ac](https://github.com/schaurian/taldro/commit/82ad0ac63366febf40a7380a3b842c6bbce72bcc))
* **web:** sort numbers by their digits and break quantity ties by name ([#375](https://github.com/schaurian/taldro/issues/375)) ([d0d57ab](https://github.com/schaurian/taldro/commit/d0d57abfa8716a97ad947e503bb41fa09d81cc41))

## [0.16.0](https://github.com/schaurian/taldro/compare/v0.15.0...v0.16.0) (2026-09-23)


### ⚠ BREAKING CHANGES

* **api:** an import is 12 MiB of manifest, and never carries photographs ([#371](https://github.com/schaurian/taldro/issues/371))

### Features

* **api:** an import is 12 MiB of manifest, and never carries photographs ([#371](https://github.com/schaurian/taldro/issues/371)) ([ef217f9](https://github.com/schaurian/taldro/commit/ef217f9565abc61dadb816a4bc36f18b174eb2a1))
* **api:** find by photo — the draft's words through the search by meaning ([#367](https://github.com/schaurian/taldro/issues/367)) ([d451827](https://github.com/schaurian/taldro/commit/d451827fff6416d04f9300e3eb8170cefaa2dcde))
* **api:** the find-by-photo contract — POST /inventories/{inv}/ai/find ([#363](https://github.com/schaurian/taldro/issues/363)) ([b4147e2](https://github.com/schaurian/taldro/commit/b4147e2ed0a326ba753c5d24adcc821fbdff5ab9))
* **app:** answer a restore in the row it changed ([#364](https://github.com/schaurian/taldro/issues/364)) ([15ddbe0](https://github.com/schaurian/taldro/commit/15ddbe081a8dfb075e0297e02578381c4eaa5a2a))
* **app:** import sends inventory.json, then each photograph, resumably ([#368](https://github.com/schaurian/taldro/issues/368)) ([6fd5b53](https://github.com/schaurian/taldro/commit/6fd5b53da6d22abc8129e53e5efc944f788d21db))
* **app:** New item — one AI action, drafted chips that undo themselves, sections ([#358](https://github.com/schaurian/taldro/issues/358)) ([d957475](https://github.com/schaurian/taldro/commit/d957475f48189bdb08ca0f0028c2e4b01b12a8d1))
* **app:** show the request id on error banners ([#362](https://github.com/schaurian/taldro/issues/362)) ([a915ae8](https://github.com/schaurian/taldro/commit/a915ae8d908e51c51806c79d84050abe4e0ad710))
* **app:** sort Home by number and quantity ([#365](https://github.com/schaurian/taldro/issues/365)) ([10aa0b9](https://github.com/schaurian/taldro/commit/10aa0b940e11ac84b8ff7b4fb5ddf9122101a493))
* **ui:** find by photo — AI photo in Look up, and Create it from this photo ([#369](https://github.com/schaurian/taldro/issues/369)) ([60168da](https://github.com/schaurian/taldro/commit/60168dae075cedbcd0237a8c2c46d0c2c0bbe497))
* **ui:** import sends inventory.json, then each photograph, resumably ([#360](https://github.com/schaurian/taldro/issues/360)) ([edef154](https://github.com/schaurian/taldro/commit/edef1546e1db052aa04f96fa8b3462baaf650906))


### Bug Fixes

* **ios:** answer export compliance in Info.plist ([#359](https://github.com/schaurian/taldro/issues/359)) ([e099af3](https://github.com/schaurian/taldro/commit/e099af35248bd9181ce2d1917f303c0126f720c5))

## [0.15.0](https://github.com/schaurian/taldro/compare/v0.14.0...v0.15.0) (2026-09-22)


### ⚠ BREAKING CHANGES

* **api:** AI allowances from the plan; TALDRO_AI_UNLIMITED_EMAILS retired ([#340](https://github.com/schaurian/taldro/issues/340))

### Features

* **api:** AI allowances from the plan; TALDRO_AI_UNLIMITED_EMAILS retired ([#340](https://github.com/schaurian/taldro/issues/340)) ([a14f38d](https://github.com/schaurian/taldro/commit/a14f38dbfed7eb68118c561c114bad7b5f17dcb7))
* **api:** item limits — one guard, the Free 2 000, a plan's own, imports and restores ([#332](https://github.com/schaurian/taldro/issues/332)) ([7016996](https://github.com/schaurian/taldro/commit/70169968f50fb7f3550b31e01620791575db24e9))
* **api:** Teams seats gate growth — invites, registrations, promotions ([#339](https://github.com/schaurian/taldro/issues/339)) ([d34fc94](https://github.com/schaurian/taldro/commit/d34fc94edd2ca1535a74443e8a1ef2d6c4975e56))
* **api:** the import contract — a manifest-only archive and the id map ([#347](https://github.com/schaurian/taldro/issues/347)) ([64c10c6](https://github.com/schaurian/taldro/commit/64c10c68389a3205791b9d64e0cc59f29aece19c))
* **app:** plans — the refusals where the action is, and the AI counters ([#337](https://github.com/schaurian/taldro/issues/337)) ([8b5e6e5](https://github.com/schaurian/taldro/commit/8b5e6e580a8e28ec257eac354371f27b46eedb3a))
* **ui:** call AI if it's AI — every control that spends an action says so ([#348](https://github.com/schaurian/taldro/issues/348)) ([946754a](https://github.com/schaurian/taldro/commit/946754a8de965516e8e73e1bde9d2bf20aa86f39))
* **ui:** the New item form, with one AI action ([#353](https://github.com/schaurian/taldro/issues/353)) ([dc43542](https://github.com/schaurian/taldro/commit/dc43542d7f0f2f3068c4edad2f08f6f8867d69cf))


### Bug Fixes

* **api:** an import re-counts under the pool lock, and three plan rules get their tests ([#354](https://github.com/schaurian/taldro/issues/354)) ([81377ec](https://github.com/schaurian/taldro/commit/81377ec0b88ed03c0b0f3bd51c0e4d2372c8e26a))
* **ios:** the NFC entitlement asks for TAG only ([#355](https://github.com/schaurian/taldro/issues/355)) ([7e1e4cd](https://github.com/schaurian/taldro/commit/7e1e4cdaf38f17cd5eac2200d67d6fcd9ea6cc73))
* **ui:** the import's plan refusal links to the plan ([#357](https://github.com/schaurian/taldro/issues/357)) ([472c19d](https://github.com/schaurian/taldro/commit/472c19dc4ec2cc62dd2153dbf41cb9ba2e31d85f))

## [0.14.0](https://github.com/schaurian/taldro/compare/v0.13.0...v0.14.0) (2026-09-22)


### Features

* **api:** redeeming and releasing a plan key ([#324](https://github.com/schaurian/taldro/issues/324)) ([666e16a](https://github.com/schaurian/taldro/commit/666e16a9e38db8530b577d576eb2edadce1bc7a4))
* **app:** plans — the plan screen, entering a key, and removing one ([#327](https://github.com/schaurian/taldro/issues/327)) ([3689763](https://github.com/schaurian/taldro/commit/3689763f995a89b25c77e8ae50dc76a7bb47bd0e))
* **app:** plans — the two new errors, the wording table, and the About line in Settings ([#320](https://github.com/schaurian/taldro/issues/320)) ([6720027](https://github.com/schaurian/taldro/commit/67200274b9b46ca8d39ab654d0ce8f7ebe8cf9a2))
* **ui:** Settings → Plan — seats, items, AI, entering a key and removing one ([#321](https://github.com/schaurian/taldro/issues/321)) ([a225195](https://github.com/schaurian/taldro/commit/a225195bc11639d9190ba4a5ddb25470186cbe62))
* **ui:** the plan's refusals where the action is, and the covering plan's AI counter ([#330](https://github.com/schaurian/taldro/issues/330)) ([7e04292](https://github.com/schaurian/taldro/commit/7e0429238ffac06ea1d3ce3397d271d373f2d275))


### Bug Fixes

* **api:** the server holds to its own document — raw text length, and undeclared query parameters ([#325](https://github.com/schaurian/taldro/issues/325)) ([a558de8](https://github.com/schaurian/taldro/commit/a558de8d4e7b7a1ff3533f224ab15c8c8426896f))
* **app:** a remove control never takes the row from the words beside it ([#326](https://github.com/schaurian/taldro/issues/326)) ([10d48fb](https://github.com/schaurian/taldro/commit/10d48fb4e7ee0e1df5ed6e350bf92f03af3b2b86))
* **app:** the sign-in screen keeps the reset link's place from the first frame ([#333](https://github.com/schaurian/taldro/issues/333)) ([7b2277c](https://github.com/schaurian/taldro/commit/7b2277ca55496c471bc8241dbd039e43f8f0583b))

## [0.13.0](https://github.com/schaurian/taldro/compare/v0.12.0...v0.13.0) (2026-09-21)


### Features

* **api:** a draft names the brand where it helps, and always as a property ([#302](https://github.com/schaurian/taldro/issues/302)) ([6ac0436](https://github.com/schaurian/taldro/commit/6ac043608c879df77e7d7d8e8fc8a61865dfe706))
* **api:** plan resolution, instance mode and GET /me/plan ([#318](https://github.com/schaurian/taldro/issues/318)) ([92a262f](https://github.com/schaurian/taldro/commit/92a262fd8b96e81df9c3b4407c6a4102f2410b30))
* **api:** taldro set-password, for a self-hoster with mail off ([#300](https://github.com/schaurian/taldro/issues/300)) ([b460749](https://github.com/schaurian/taldro/commit/b460749b7bc52b1edd4ce730bd906e645c814a6b))
* **api:** the AI allowance arithmetic — rollover, oldest first, per person ([#311](https://github.com/schaurian/taldro/issues/311)) ([32e8e55](https://github.com/schaurian/taldro/commit/32e8e553c6d88ef681a806e2d530b8541651f054))
* **api:** the plans contract — /me/plan, the refusals, /me/ai and /server ([#310](https://github.com/schaurian/taldro/issues/310)) ([6566c63](https://github.com/schaurian/taldro/commit/6566c63d3ae9c20752fb85877199ef33a3fca1b4))
* **ui:** the plans foundation — the wording table, the calls, and the About line ([#316](https://github.com/schaurian/taldro/issues/316)) ([36b88a3](https://github.com/schaurian/taldro/commit/36b88a36427c51c18e542c3dba617597a8da5c25))


### Bug Fixes

* **api:** a credential change cannot be undone by a request already in flight ([#314](https://github.com/schaurian/taldro/issues/314)) ([7e705e5](https://github.com/schaurian/taldro/commit/7e705e5cdc8cc9baf1db748a9c5f7250d7e24813))
* **api:** ask taldro counts an unreadable reply, tells ages itself and answers in the asker's language ([#313](https://github.com/schaurian/taldro/issues/313)) ([3c689e0](https://github.com/schaurian/taldro/commit/3c689e057a3643da055f2ad82ad07965bf7ab91c))
* **api:** the plan_key ledger lives under XDG_DATA_HOME ([#306](https://github.com/schaurian/taldro/issues/306)) ([e82b5e9](https://github.com/schaurian/taldro/commit/e82b5e99183a403cdef125fec2135bd2a3fea735))

## [0.12.0](https://github.com/schaurian/taldro/compare/v0.11.0...v0.12.0) (2026-09-21)


### Features

* **api:** a healthcheck subcommand for both containers ([#244](https://github.com/schaurian/taldro/issues/244)) ([16f45c4](https://github.com/schaurian/taldro/commit/16f45c43f583fb0a6945a04399840bb15a87ab2f))
* **api:** AI configuration, the provider switch and the fake provider ([#215](https://github.com/schaurian/taldro/issues/215)) ([c6eaa03](https://github.com/schaurian/taldro/commit/c6eaa03cbaf6c226f2aea11a88dfae0d0f5ad776))
* **api:** ask taldro ([#282](https://github.com/schaurian/taldro/issues/282)) ([78f9dd2](https://github.com/schaurian/taldro/commit/78f9dd20ac96e90befbbe69c8a8b7e66197db257))
* **api:** autofill from photo, the usage ledger and the AI allowance ([#223](https://github.com/schaurian/taldro/issues/223)) ([4a67acd](https://github.com/schaurian/taldro/commit/4a67acd9235fbd31d946a97aa0afb626d0c6d2c0))
* **api:** embedding refresh, the backfill and per-action accounting ([#276](https://github.com/schaurian/taldro/issues/276)) ([4d3b9ea](https://github.com/schaurian/taldro/commit/4d3b9ea74a729f3177c76c8876cd7fa883a3213c))
* **api:** import an export archive into a new inventory ([#278](https://github.com/schaurian/taldro/issues/278)) ([5a008c7](https://github.com/schaurian/taldro/commit/5a008c745e14a7d0f9fd4845f433328b71c592be))
* **api:** pgvector, the embeddings schema and the in-process embedder ([#264](https://github.com/schaurian/taldro/issues/264)) ([10dc84a](https://github.com/schaurian/taldro/commit/10dc84aa85503cf9b94aeb59106b9b9995d75f54))
* **api:** smart search ([#279](https://github.com/schaurian/taldro/issues/279)) ([54ecfa8](https://github.com/schaurian/taldro/commit/54ecfa8a8623a227528faefbb2c9a056cc2eefc1))
* **api:** the contract for ask taldro and smart search ([#247](https://github.com/schaurian/taldro/issues/247)) ([50c263a](https://github.com/schaurian/taldro/commit/50c263a41cb021a368984c7cb0ad462cfeeda807))
* **api:** the import contract ([#272](https://github.com/schaurian/taldro/issues/272)) ([b98f182](https://github.com/schaurian/taldro/commit/b98f1824a6ca1ab6178f8823367f7890feb182ab))
* **api:** the plan key — format, Ed25519 verification and status ([#248](https://github.com/schaurian/taldro/issues/248)) ([c6c80a9](https://github.com/schaurian/taldro/commit/c6c80a9dde8f920ed8f28ca35440026826d7344d))
* **api:** the plan_key issuing tool — keygen, issue, inspect and its ledger ([#255](https://github.com/schaurian/taldro/issues/255)) ([3ad9dc7](https://github.com/schaurian/taldro/commit/3ad9dc7ce4fd993e6777535af8508346972208bb))
* **api:** trust the production plan key ids 2026a and 2026b ([#260](https://github.com/schaurian/taldro/issues/260)) ([ba3159f](https://github.com/schaurian/taldro/commit/ba3159f52ffa7a3388d0f502c6913ddf2db08d6c))
* **app:** API tokens with kind, expiry and read-only, and the auth e2e flows ([#254](https://github.com/schaurian/taldro/issues/254)) ([5dbd388](https://github.com/schaurian/taldro/commit/5dbd3880ac6b8a982e6406e78800885f73297c34))
* **app:** ask taldro — the conversation, the threads and the way in from Home ([#284](https://github.com/schaurian/taldro/issues/284)) ([63ee369](https://github.com/schaurian/taldro/commit/63ee369154442add8bebcec9072fe505e9bdf502))
* **app:** draft a new item from its photograph ([#275](https://github.com/schaurian/taldro/issues/275)) ([2d01fa3](https://github.com/schaurian/taldro/commit/2d01fa33ecf7932296dff3b6ed4f672bc9b82522))
* **app:** email verification state, Resend and Change email ([#234](https://github.com/schaurian/taldro/issues/234)) ([27abcab](https://github.com/schaurian/taldro/commit/27abcab724ac8531d8663fbe5171007fcfc9dd9a))
* **app:** forgot password and registration mode on sign-in ([#226](https://github.com/schaurian/taldro/issues/226)) ([44efa45](https://github.com/schaurian/taldro/commit/44efa45733122ccb1be38db3a609cf59a649d200))
* **app:** import an inventory from the Inventories screen ([#297](https://github.com/schaurian/taldro/issues/297)) ([e81dd7b](https://github.com/schaurian/taldro/commit/e81dd7b515b88a5b144265cc14b0c92648643222))
* **app:** reach a self-hosted server on your own network ([#273](https://github.com/schaurian/taldro/issues/273)) ([1b470b3](https://github.com/schaurian/taldro/commit/1b470b306ee4717e342f498e234ae2a5c331b793))
* **app:** read GET /server and hold every auth sentence in one object ([#217](https://github.com/schaurian/taldro/issues/217)) ([982d582](https://github.com/schaurian/taldro/commit/982d58233291b44e65e3915bd1e412ea797201dd))
* **app:** read the server's AI capability and add the Settings block ([#271](https://github.com/schaurian/taldro/issues/271)) ([40905ed](https://github.com/schaurian/taldro/commit/40905edf0e7b5df25796954b19e7b9eba571440d))
* **app:** search by meaning, as a second section under Home's list ([#288](https://github.com/schaurian/taldro/issues/288)) ([e1002d3](https://github.com/schaurian/taldro/commit/e1002d3afe9e9a5d5c32b2d85bc9fca26086353a))
* **app:** the ask and search wire, the slice 2 words, and Speak answers ([#280](https://github.com/schaurian/taldro/issues/280)) ([c30c9ac](https://github.com/schaurian/taldro/commit/c30c9ac3547fc00410cf0eec197a861460dd6bda))
* **app:** voice in and voice out for ask taldro, on the device ([#287](https://github.com/schaurian/taldro/issues/287)) ([952b69d](https://github.com/schaurian/taldro/commit/952b69db012cfb860cb52f07caf741779dc20314))
* **chart:** AI settings, the ai-api-key secret key and the provider egress ([#235](https://github.com/schaurian/taldro/issues/235)) ([cdc82e8](https://github.com/schaurian/taldro/commit/cdc82e8ef6824dbda2ecc787de7b32c9aa888155))
* **chart:** smart search settings ([#283](https://github.com/schaurian/taldro/issues/283)) ([c699d20](https://github.com/schaurian/taldro/commit/c699d20339c8a7f5e034c82a77bf25911ae0e5a9))
* **selfhost:** one compose file, one env file, one command ([#253](https://github.com/schaurian/taldro/issues/253)) ([26dcdeb](https://github.com/schaurian/taldro/commit/26dcdebd06824ca66fe2cf04452623bb10dfe648))
* **ui:** ask taldro, with its conversations kept on the server ([#266](https://github.com/schaurian/taldro/issues/266)) ([5015314](https://github.com/schaurian/taldro/commit/5015314b8b29960429df77731fc271c594127335))
* **ui:** draft an item from its photo on the new-item form ([#242](https://github.com/schaurian/taldro/issues/242)) ([18cce40](https://github.com/schaurian/taldro/commit/18cce409fca9474f92565ba665087e353d17579a))
* **ui:** import an inventory on the web, and the proxy path it needs ([#285](https://github.com/schaurian/taldro/issues/285)) ([289e010](https://github.com/schaurian/taldro/commit/289e010585301e0cd54aba9ed221c7fe0e5579d8))
* **ui:** password reset, email verification, and the pages the mails link to ([#219](https://github.com/schaurian/taldro/issues/219)) ([467ac70](https://github.com/schaurian/taldro/commit/467ac70d03dd1053f22152bda829497286e548d7))
* **ui:** search by meaning, and the AI counter that counts questions ([#263](https://github.com/schaurian/taldro/issues/263)) ([b373287](https://github.com/schaurian/taldro/commit/b3732870e18b29acb6f1f66027480f47a63d77a0))
* **ui:** the account's email, the verification banner, and API tokens ([#220](https://github.com/schaurian/taldro/issues/220)) ([775a268](https://github.com/schaurian/taldro/commit/775a268cee01609195547d10ea3bc432f184f8dc))
* **ui:** the inventory nav uses Android's words ([#249](https://github.com/schaurian/taldro/issues/249)) ([2cac585](https://github.com/schaurian/taldro/commit/2cac585c6237869b779e97aeed82709bf510afbd))
* **ui:** the server's AI capability, the draft switch and the privacy copy ([#236](https://github.com/schaurian/taldro/issues/236)) ([0079cc5](https://github.com/schaurian/taldro/commit/0079cc53e786cbbd66974311af38210a2d1d2363))
* **ui:** the server's capabilities, the mail calls, and the words for them ([#216](https://github.com/schaurian/taldro/issues/216)) ([41baff4](https://github.com/schaurian/taldro/commit/41baff49b0f9a1a70a49e9848b9fb46a5655aeea))


### Bug Fixes

* **api:** a credential change ends every open mail link ([#241](https://github.com/schaurian/taldro/issues/241)) ([2e051bd](https://github.com/schaurian/taldro/commit/2e051bd6247f4d11d6aa0f914053db46e210b416))
* **api:** a draft asks for every field that cannot be harmfully invented ([#269](https://github.com/schaurian/taldro/issues/269)) ([036429d](https://github.com/schaurian/taldro/commit/036429d5c8f8bc4972a0fb37805e45c17c416b37))
* **api:** a NUL in the search term is a 422, not a 500 ([#286](https://github.com/schaurian/taldro/issues/286)) ([ecf08df](https://github.com/schaurian/taldro/commit/ecf08dfd7f102f6519842ddffaa648d932a7fb0d))
* **api:** an AI call the provider may have billed is always counted ([#293](https://github.com/schaurian/taldro/issues/293)) ([f535198](https://github.com/schaurian/taldro/commit/f535198b8d7b92ee910c82d12ffd142cd2d808f9))
* **api:** an import cannot hold the server hostage ([#294](https://github.com/schaurian/taldro/issues/294)) ([5bf7bcd](https://github.com/schaurian/taldro/commit/5bf7bcd7e45a9c833fbc764e71ff295c9260f39c))
* **api:** ask taldro never shows an answer with no words, and every list keeps its items ([#299](https://github.com/schaurian/taldro/issues/299)) ([76aaa53](https://github.com/schaurian/taldro/commit/76aaa53551dbecf0b82e3b4a8a9bb8950b6bca32))
* **api:** the AI draft schema must use closed objects only ([#250](https://github.com/schaurian/taldro/issues/250)) ([ae717ec](https://github.com/schaurian/taldro/commit/ae717ecf9cc3231e5e15d0ac0c499f7c255c3980))
* **api:** the limiters' maps are bounded, and forgot answers in constant time ([#256](https://github.com/schaurian/taldro/issues/256)) ([964cb49](https://github.com/schaurian/taldro/commit/964cb49938490db60755f07c82ce4bce185528a7))
* **app:** drop the dangling confirm-open-link references and catch the next one ([#258](https://github.com/schaurian/taldro/issues/258)) ([5e366cf](https://github.com/schaurian/taldro/commit/5e366cf4c439dd66942acdd2fd3f21b7b2186400))
* **app:** flow 21 writes its screenshots into the run directory ([#292](https://github.com/schaurian/taldro/issues/292)) ([7e05b07](https://github.com/schaurian/taldro/commit/7e05b07506d070f87ba5b183deb7479062500188))
* **ci:** one nightly issue, not one per run ([#233](https://github.com/schaurian/taldro/issues/233)) ([a96d08b](https://github.com/schaurian/taldro/commit/a96d08b6d9a0ef9e967f2deb0bfcc1a5ac45c85c))
* **e2e:** flow 17 taps only whole controls and sends BACK only to a keyboard ([#295](https://github.com/schaurian/taldro/issues/295)) ([8ccb1eb](https://github.com/schaurian/taldro/commit/8ccb1eb294530159f3d7309d2fb253d0287df182))
* **ui:** every way of closing the token dialog forgets the secret ([#259](https://github.com/schaurian/taldro/issues/259)) ([e05bdc7](https://github.com/schaurian/taldro/commit/e05bdc7ff2b3a19a344a5b3e5c0fd1e4005a0140))

## [0.11.0](https://github.com/schaurian/taldro/compare/v0.10.0...v0.11.0) (2026-09-18)


### Features

* **api:** API tokens with kind, expiry and read-only; hourly purge ([#210](https://github.com/schaurian/taldro/issues/210)) ([d4e7b50](https://github.com/schaurian/taldro/commit/d4e7b50ac7bbdc5b2724cf60e52780e2a0e1d8bd))
* **api:** mail sink, migration, mail settings, server info, verification mail ([#160](https://github.com/schaurian/taldro/issues/160)) ([3236f5b](https://github.com/schaurian/taldro/commit/3236f5b4528941742fb6638b0fbcce16ce243033))
* **api:** verify, resend, forgot, reset, email change, per-address limits ([#204](https://github.com/schaurian/taldro/issues/204)) ([8a8c8fb](https://github.com/schaurian/taldro/commit/8a8c8fb9d4a38d372d1472a275605841c4f18642))
* **app:** export an inventory from Settings ([#164](https://github.com/schaurian/taldro/issues/164)) ([456f7a0](https://github.com/schaurian/taldro/commit/456f7a035de03dcb0ba95325b83165757f331ef4))
* **app:** print QR labels ([#176](https://github.com/schaurian/taldro/issues/176)) ([707d645](https://github.com/schaurian/taldro/commit/707d64580fcb0a7f7a142d037d0f89dc6b398bb0))
* **app:** the iOS camera, photo, NFC and Tap to scan seams ([#172](https://github.com/schaurian/taldro/issues/172)) ([4b9257f](https://github.com/schaurian/taldro/commit/4b9257f3085e7ea816bed99abf334315c6e5f92a))
* **app:** the iOS host app, universal links and its association document ([#173](https://github.com/schaurian/taldro/issues/173)) ([a113895](https://github.com/schaurian/taldro/commit/a113895945fdd84c1daae6f199baa68060ed8486))
* **app:** the mark and the wordmark together on the sign-in screen ([#203](https://github.com/schaurian/taldro/issues/203)) ([658b4a9](https://github.com/schaurian/taldro/commit/658b4a95149656dec4e899c28d3436058107c011))
* **chart:** registration, mail settings and SMTP egress ([#211](https://github.com/schaurian/taldro/issues/211)) ([ebc7a56](https://github.com/schaurian/taldro/commit/ebc7a56877c1c002094f02dbcc6824ace34dcb26))
* ship the SVG logo and recover wedged emulators ([#195](https://github.com/schaurian/taldro/issues/195)) ([dc866c3](https://github.com/schaurian/taldro/commit/dc866c31c590bf664ea72304e33060dbc2797ee0))
* **ui:** printable labels and /t/&lt;tag&gt; ([#178](https://github.com/schaurian/taldro/issues/178)) ([63aa64e](https://github.com/schaurian/taldro/commit/63aa64ed5dd1453e65997132e112b1dd44b73d41))
* **web:** the mark next to the wordmark on the signed-out screens ([#202](https://github.com/schaurian/taldro/issues/202)) ([51cae29](https://github.com/schaurian/taldro/commit/51cae295c64796ab943e11538f908dc5c5725e7a))


### Bug Fixes

* **api:** count the tags/generate row in the RETURNS array ([#170](https://github.com/schaurian/taldro/issues/170)) ([3203373](https://github.com/schaurian/taldro/commit/3203373b8724030a49627aa921411e6fca3be76e))
* **app:** square corners on the in-app logo ([#199](https://github.com/schaurian/taldro/issues/199)) ([333600d](https://github.com/schaurian/taldro/commit/333600d193a83e8f9eec568f4b4c6ca7d822055d))
* **e2e:** find the exported archive under the real storage root ([#171](https://github.com/schaurian/taldro/issues/171)) ([abe66be](https://github.com/schaurian/taldro/commit/abe66bea267e211ece3edcea295ec942df0be297))
* restore what the squash of [#204](https://github.com/schaurian/taldro/issues/204) reverted ([#196](https://github.com/schaurian/taldro/issues/196) to [#201](https://github.com/schaurian/taldro/issues/201)) ([#206](https://github.com/schaurian/taldro/issues/206)) ([a92dd3f](https://github.com/schaurian/taldro/commit/a92dd3fb840405b1a424c85e4d8aecea34316d34))

## [0.10.0](https://github.com/schaurian/taldro/compare/v0.9.1...v0.10.0) (2026-09-16)


### Features

* **api:** export an inventory as a zip file ([#155](https://github.com/schaurian/taldro/issues/155)) ([2e7f111](https://github.com/schaurian/taldro/commit/2e7f1116d847f5482037a8132aba5429bcc8d306))
* **api:** generate printable tags ([#157](https://github.com/schaurian/taldro/issues/157)) ([3cd3c6a](https://github.com/schaurian/taldro/commit/3cd3c6abf06820149a4dc4b1e7a2ec9605bf2933))
* **app:** read every code format and normalise payloads ([#152](https://github.com/schaurian/taldro/issues/152)) ([cd2755d](https://github.com/schaurian/taldro/commit/cd2755d13fd6f01ed6db8c77dfafb98a1d007dbf))
* **app:** the iOS build host and an iOS framework on the Darwin engine ([#156](https://github.com/schaurian/taldro/issues/156)) ([920ce6f](https://github.com/schaurian/taldro/commit/920ce6fa74add994404ed399473ce124b3912c15))
* **app:** the iOS Keychain session and the UIKit platform seams ([#162](https://github.com/schaurian/taldro/issues/162)) ([6102134](https://github.com/schaurian/taldro/commit/6102134f24ddafa75e3ce04affb3d6b8fdd9b45a))
* **chart:** describe both environments as CloudNativePG in the examples and goldens ([#153](https://github.com/schaurian/taldro/issues/153)) ([9617987](https://github.com/schaurian/taldro/commit/96179873cf80b754c868af1e66fb78a004fa5493))
* **chart:** let the API's egress policy name an external database ([#151](https://github.com/schaurian/taldro/issues/151)) ([cec5625](https://github.com/schaurian/taldro/commit/cec56257e014720b90c74d612fd49bc1dcdab2d2))
* **chart:** read DATABASE_URL from an external database Secret ([#149](https://github.com/schaurian/taldro/issues/149)) ([84d977b](https://github.com/schaurian/taldro/commit/84d977b049d18110108cc4bf7ff6a31206eecb36))
* **web:** export an inventory from Settings ([#158](https://github.com/schaurian/taldro/issues/158)) ([b5d2ed8](https://github.com/schaurian/taldro/commit/b5d2ed8bc9aec02fe1a08b3d7ebd1990d49f4445))


### Bug Fixes

* **api:** keep the item restore out of the fuzzer's stateful phase ([#138](https://github.com/schaurian/taldro/issues/138)) ([e00a3bb](https://github.com/schaurian/taldro/commit/e00a3bbdabb064da30107dd802eb15f4bf3c8fdb))
* **web:** create, move and trash parity ([#143](https://github.com/schaurian/taldro/issues/143), rows C1-C7, M1-M4, T1-T8) ([#161](https://github.com/schaurian/taldro/issues/161)) ([cbfa486](https://github.com/schaurian/taldro/commit/cbfa48672a042e6c5eff6c76fccc0a773eb5fd1c))
* **web:** home and browse parity ([#143](https://github.com/schaurian/taldro/issues/143), rows H1-H21, B1-B13) ([#154](https://github.com/schaurian/taldro/issues/154)) ([4f0d74f](https://github.com/schaurian/taldro/commit/4f0d74fa203e1f5dcd81c82d3db1fd24abe3cb84))
* **web:** item and resolve parity ([#143](https://github.com/schaurian/taldro/issues/143), rows I1-I21, R1-R18) ([#159](https://github.com/schaurian/taldro/issues/159)) ([49a0003](https://github.com/schaurian/taldro/commit/49a0003d812374a43f65a1ff818ed9eb84743550))
* **web:** settings, people and account parity ([#143](https://github.com/schaurian/taldro/issues/143), rows S1-S16, P1-P5, V1-V6, A1-A8) ([#163](https://github.com/schaurian/taldro/issues/163)) ([e3ae5c5](https://github.com/schaurian/taldro/commit/e3ae5c5afbdaf44104de0c3396d5b3055a1f2c73))

## [0.9.1](https://github.com/schaurian/taldro/compare/v0.9.0...v0.9.1) (2026-09-15)


### Bug Fixes

* **app:** the redesign reviews' leftovers ([#135](https://github.com/schaurian/taldro/issues/135)) ([7368244](https://github.com/schaurian/taldro/commit/7368244adbce3461bfdd6ffea025b3594fe0ddb7))

## [0.9.0](https://github.com/schaurian/taldro/compare/v0.8.0...v0.9.0) (2026-09-15)


### Features

* **app:** show, edit and settle every item's number ([#128](https://github.com/schaurian/taldro/issues/128)) ([b62d1fc](https://github.com/schaurian/taldro/commit/b62d1fcabfc17430a65f7e62e666e4ebe9802e53))


### Bug Fixes

* **api:** refuse a request body that is not a JSON object ([#133](https://github.com/schaurian/taldro/issues/133)) ([a26fcdc](https://github.com/schaurian/taldro/commit/a26fcdc994e3963eaffd4f86019fa7ffd394bae1))

## [0.8.0](https://github.com/schaurian/taldro/compare/v0.7.0...v0.8.0) (2026-09-14)


### Features

* **api:** give every item a number, 000-000 to 999-999, per inventory ([#118](https://github.com/schaurian/taldro/issues/118)) ([46add46](https://github.com/schaurian/taldro/commit/46add465a52cb31b1a8b2793b6b9a9c62865e1e3))
* **app:** redesign step 3 — HubRoute, TrashRoute, back targets everywhere ([#111](https://github.com/schaurian/taldro/issues/111)) ([304ee2b](https://github.com/schaurian/taldro/commit/304ee2b9aefea74ec88bf4c3b5f17458d9ebb61b))
* **app:** redesign step 4 — Home, the inventory on the scan route, and the state bloom ([#117](https://github.com/schaurian/taldro/issues/117)) ([7ecc7b5](https://github.com/schaurian/taldro/commit/7ecc7b5a99ec68cb7c3cc5f90d180978d0f3f946))
* **app:** redesign step 5 — the resolve sheet says where it belongs ([#113](https://github.com/schaurian/taldro/issues/113)) ([963d6e9](https://github.com/schaurian/taldro/commit/963d6e90af97a525b1016dbce2396dda696f2bda))
* **app:** redesign step 6 — the Place screen and the Item screen ([#116](https://github.com/schaurian/taldro/issues/116)) ([18f3587](https://github.com/schaurian/taldro/commit/18f35878abd58fd8fb0601adaec02150c2fd0e8f))
* **app:** redesign step 7 — the hub, trash, inventories, settings and members ([#114](https://github.com/schaurian/taldro/issues/114)) ([0ca31cb](https://github.com/schaurian/taldro/commit/0ca31cb41ab8cb3f8c087102d0831b3a8bf48140))
* **ui:** create a new item on a tag from the lookup screen ([#115](https://github.com/schaurian/taldro/issues/115)) ([e958a9a](https://github.com/schaurian/taldro/commit/e958a9a664784b5db7231aa04184f6de9e660a95))
* **ui:** show, edit and settle every item's number ([#122](https://github.com/schaurian/taldro/issues/122)) ([e8cd5b5](https://github.com/schaurian/taldro/commit/e8cd5b53aaa3e7ed6b0013c18fbf741b62822db8))


### Bug Fixes

* **app:** the back-target walk follows the hub link that pops ([#124](https://github.com/schaurian/taldro/issues/124)) ([120fca8](https://github.com/schaurian/taldro/commit/120fca87630ca4f77fb678e34238c717aac455cc))
* **app:** the status bar icons follow the in-app theme, not the system one ([#120](https://github.com/schaurian/taldro/issues/120)) ([e9b5a49](https://github.com/schaurian/taldro/commit/e9b5a491ddff70f9a97917a53b695640bf6313f8))

## [0.7.0](https://github.com/schaurian/taldro/compare/v0.6.1...v0.7.0) (2026-09-13)


### Features

* **api:** a trashed item yields its tag to a live one ([#106](https://github.com/schaurian/taldro/issues/106)) ([a739016](https://github.com/schaurian/taldro/commit/a7390168e4f143940a13025ac86b2e3d83c0a9ce))
* **app:** cursor pagination, the index path walk, and the sheet's path type ([#108](https://github.com/schaurian/taldro/issues/108)) ([b42f42c](https://github.com/schaurian/taldro/commit/b42f42cd52d86a2784250b909d8258844beef5d0))
* **app:** launch the app from a tag waved at the phone ([#107](https://github.com/schaurian/taldro/issues/107)) ([19eb819](https://github.com/schaurian/taldro/commit/19eb819cea0cf4f2c1dd95c2ccf7457ee1716548))
* **app:** redesign step 1 — insets, shapes, icons, dates, the empty state, a content-height ThumbBar ([#109](https://github.com/schaurian/taldro/issues/109)) ([0afaaca](https://github.com/schaurian/taldro/commit/0afaaca0a7964cc3fdee737e018f1dc0118b7f9f))

## [0.6.1](https://github.com/schaurian/taldro/compare/v0.6.0...v0.6.1) (2026-09-13)


### Bug Fixes

* **app:** four silent failures on Item and the pickers, and the missing window insets ([#102](https://github.com/schaurian/taldro/issues/102)) ([a7676e9](https://github.com/schaurian/taldro/commit/a7676e988b67c8bbe4c958d475bb25db0a8c69df))
* **app:** keep the Scan screen's idle content off the status bar ([#105](https://github.com/schaurian/taldro/issues/105)) ([5735ea0](https://github.com/schaurian/taldro/commit/5735ea0e6af0a10a9183f89ebec69f349a1c04a8))

## [0.6.0](https://github.com/schaurian/taldro/compare/v0.5.0...v0.6.0) (2026-09-13)


### Features

* **app:** browse the item tree, search it, and add from it ([#85](https://github.com/schaurian/taldro/issues/85)) ([73d010a](https://github.com/schaurian/taldro/commit/73d010a5add755e1ff2e0612e7d26c6227692d6b))
* **app:** camera and photo ([#101](https://github.com/schaurian/taldro/issues/101)) ([fcc78d8](https://github.com/schaurian/taldro/commit/fcc78d81947e76d8a5888db8f3f3a394b2f8ae25))
* **app:** item detail with inline edits, properties, tags, move and trash ([#86](https://github.com/schaurian/taldro/issues/86)) ([955acc6](https://github.com/schaurian/taldro/commit/955acc60ed9b4e8e43a5bf4c9ceba07a6ee749b6))
* **app:** repaint the theme onto the shared design tokens ([#93](https://github.com/schaurian/taldro/issues/93)) ([c49f032](https://github.com/schaurian/taldro/commit/c49f032108f9b3c28044954a4299301d0b609881))
* **app:** settings and members ([#91](https://github.com/schaurian/taldro/issues/91)) ([4e87ee9](https://github.com/schaurian/taldro/commit/4e87ee9c9954d5aeb1b50e841d08ec4d01da2fbd))
* **ui:** a trashed lookup hit and a real viewfinder in the screenshot harness ([#98](https://github.com/schaurian/taldro/issues/98)) ([a8d2abb](https://github.com/schaurian/taldro/commit/a8d2abbd914015be1f4544172f16829dfb5aa6d2))
* **ui:** rebuild the web UI on Mantine ([#89](https://github.com/schaurian/taldro/issues/89)) ([68654e8](https://github.com/schaurian/taldro/commit/68654e8ac143a0b05c645ad13b08acfe52893df5))
* **ui:** tag lookup and QR scanning in the browser ([#88](https://github.com/schaurian/taldro/issues/88)) ([4aae3c3](https://github.com/schaurian/taldro/commit/4aae3c350c4af527fffbb224bcf35ff656c3eca2))
* **ui:** the trash — restore, purge one, purge all ([#83](https://github.com/schaurian/taldro/issues/83)) ([b3a55ce](https://github.com/schaurian/taldro/commit/b3a55cef40153f837e245b2730aeec4f109b1b5b))


### Bug Fixes

* **app:** give the theme a root Surface so dark mode has readable text ([#96](https://github.com/schaurian/taldro/issues/96)) ([8ac2a3f](https://github.com/schaurian/taldro/commit/8ac2a3f848bf7fcbedba5415430ff157ae57156a))
* **app:** stop the e2e lock leaking into the emulator that outlives the run ([#94](https://github.com/schaurian/taldro/issues/94)) ([9b84609](https://github.com/schaurian/taldro/commit/9b846090dd4fa765f5ecf93c86c4c9cd9b29447c))
* **ui:** give control boundaries their own outline, at 3:1 ([#100](https://github.com/schaurian/taldro/issues/100)) ([9de0b77](https://github.com/schaurian/taldro/commit/9de0b7702184ac546da487aef555e72c47d0b9b1))
* **ui:** let Mantine style the app, and never render a blank page ([#99](https://github.com/schaurian/taldro/issues/99)) ([3efba7a](https://github.com/schaurian/taldro/commit/3efba7a4912928099e448965dac3e86b3c8161c5))

## [0.5.0](https://github.com/schaurian/taldro/compare/v0.4.0...v0.5.0) (2026-09-13)


### Features

* **app:** the Stow panel, its controller and the rapid-add session ([#81](https://github.com/schaurian/taldro/issues/81)) ([7764ba6](https://github.com/schaurian/taldro/commit/7764ba69d65a94d6544cd4bd44c649452c8fedec))
* **ui:** item detail, create, the tri-state patch and trashing ([#80](https://github.com/schaurian/taldro/issues/80)) ([03f0924](https://github.com/schaurian/taldro/commit/03f0924fbae4ccab3ef67281b5c3264d8eac2f7d))
* **ui:** members, roles and the invite lifecycle ([#76](https://github.com/schaurian/taldro/issues/76)) ([844dc2b](https://github.com/schaurian/taldro/commit/844dc2bd425aeb00299ae4a37ff56ba5d00e03c7))
* **ui:** photos — downscale in the browser, upload, and display ([#82](https://github.com/schaurian/taldro/issues/82)) ([6d31fa0](https://github.com/schaurian/taldro/commit/6d31fa0e70fc083829b5e7b619888417c53be951))
* **ui:** the account screen and its active sessions ([#79](https://github.com/schaurian/taldro/issues/79)) ([bad8af4](https://github.com/schaurian/taldro/commit/bad8af4cc68bbb959c1b8ccd42d92eb574b00659))
* **ui:** the item tree, search and keyset pagination ([#77](https://github.com/schaurian/taldro/issues/77)) ([52dc487](https://github.com/schaurian/taldro/commit/52dc4874ed6bb1a76a61d5512fd3b8347b95319d))

## [0.4.0](https://github.com/schaurian/taldro/compare/v0.3.0...v0.4.0) (2026-09-12)


### Features

* **api:** seed real ids so the fuzz job reaches the API's core logic ([#65](https://github.com/schaurian/taldro/issues/65)) ([78d5fb6](https://github.com/schaurian/taldro/commit/78d5fb65488a83dd7c8637c6856954141c0a9d26))
* **app:** ResolveSheet and the one-shot controllers ([#69](https://github.com/schaurian/taldro/issues/69)) ([c0e7a15](https://github.com/schaurian/taldro/commit/c0e7a1557aedd7a91a468aa4a8686a420cb3cc4e))
* **app:** scan machine, pipeline, Tape and the Scan screen ([#63](https://github.com/schaurian/taldro/issues/63)) ([5ad4a88](https://github.com/schaurian/taldro/commit/5ad4a88a37deaeeee4390f357ec5ebfb6e70f9cd))
* **app:** tag index, item cache, repositories, resolver and image loader ([#59](https://github.com/schaurian/taldro/issues/59)) ([0cdbeff](https://github.com/schaurian/taldro/commit/0cdbeff4a345c17679668b8c5366b9219fd9506a))
* **ui:** app shell, role gating and inventories ([#70](https://github.com/schaurian/taldro/issues/70)) ([b5d5530](https://github.com/schaurian/taldro/commit/b5d5530ca5dbfc9021428e0cb6554ccef8ee06bc))
* **ui:** register and the three-state invite flow ([#67](https://github.com/schaurian/taldro/issues/67)) ([94b3c6a](https://github.com/schaurian/taldro/commit/94b3c6a0e9d3ac9a9b835c09eafee5e9555db024))
* **ui:** SPA scaffold, generated types, cookie session and sign-in ([#64](https://github.com/schaurian/taldro/issues/64)) ([211f9ba](https://github.com/schaurian/taldro/commit/211f9bae8ac3b130d6608dc24babfec458281e1e))
* **ui:** walking skeleton — taldro-ui container and the API proxy ([#61](https://github.com/schaurian/taldro/issues/61)) ([d579c50](https://github.com/schaurian/taldro/commit/d579c50f376fd5c95a7416dc064c5c1f916c53d0))


### Bug Fixes

* **api:** log without blocking the runtime on stdout ([#75](https://github.com/schaurian/taldro/issues/75)) ([e9da65c](https://github.com/schaurian/taldro/commit/e9da65c20fc0c7e0b319c041867009e146e17322))
* **app:** the Unknown sheet waits, and Back is never a dead key ([#72](https://github.com/schaurian/taldro/issues/72)) ([4b0d684](https://github.com/schaurian/taldro/commit/4b0d684d0a1b683d62fea9b62a3a64560392ba3c))
* **ui:** give the session cookie the __Host- prefix and harden the proxy ([#71](https://github.com/schaurian/taldro/issues/71)) ([2d6d2fc](https://github.com/schaurian/taldro/commit/2d6d2fc839367b19cd877b53b4d5e2afd9bc5454))


### Refactoring

* **ui:** split the route tree and the stylesheet into per-feature modules ([#73](https://github.com/schaurian/taldro/issues/73)) ([f64a178](https://github.com/schaurian/taldro/commit/f64a17866de6929034a1103a55bc8d17a7cd160d))

## [0.3.0](https://github.com/schaurian/taldro/compare/v0.2.0...v0.3.0) (2026-09-12)


### Features

* **api:** publish the validation limits and fix the contract drift ([#51](https://github.com/schaurian/taldro/issues/51)) ([fbadfb6](https://github.com/schaurian/taldro/commit/fbadfb62ee42a2ffe2af165bba53f2be257a013a))
* **app:** inventories, the active-inventory rule and the picker ([#53](https://github.com/schaurian/taldro/issues/53)) ([7fd6a42](https://github.com/schaurian/taldro/commit/7fd6a42e98560ffe08394a728bfd980c1255a6e1))
* **app:** scanner seams, NFC reader mode and the debug scan injector ([#52](https://github.com/schaurian/taldro/issues/52)) ([5c983b6](https://github.com/schaurian/taldro/commit/5c983b6f21a5f0e4085510d734ae2bf5ca3b9fa2))
* **app:** session, token store and sign-in ([#46](https://github.com/schaurian/taldro/issues/46)) ([c91e834](https://github.com/schaurian/taldro/commit/c91e834b036af271f503569877ce471a4e7f4893))


### Bug Fixes

* **api:** close the review findings left open at release ([#50](https://github.com/schaurian/taldro/issues/50)) ([5f35e45](https://github.com/schaurian/taldro/commit/5f35e45db1212ae7d732822a321a3ba58c6f64cc))

## [0.2.0](https://github.com/schaurian/taldro/compare/v0.1.0...v0.2.0) (2026-09-11)


### Features

* **api:** item images with sniffing, orientation, thumbnails and ETags ([29ec720](https://github.com/schaurian/taldro/commit/29ec72080068fbd8f7bf410b858e25ecdf7c3817))
* **api:** OpenAPI document, Swagger UI, Prometheus metrics ([#28](https://github.com/schaurian/taldro/issues/28)) ([a64b33c](https://github.com/schaurian/taldro/commit/a64b33cb3b70aee7e4a02704b2312621b123a1d3))
* **api:** tag lookup per inventory and across memberships ([#23](https://github.com/schaurian/taldro/issues/23)) ([743afca](https://github.com/schaurian/taldro/commit/743afcaca9fa56de237ed654c9b655e3cb951983))
* **api:** timeouts, compression, body limit, graceful shutdown ([#35](https://github.com/schaurian/taldro/issues/35)) ([1b9c66a](https://github.com/schaurian/taldro/commit/1b9c66a363785818fe6a2352312c366892443a75))
* **app:** generated client, TaldroClient and patch bodies ([#36](https://github.com/schaurian/taldro/issues/36)) ([b7c267b](https://github.com/schaurian/taldro/commit/b7c267b4d7ea06599ce6e5c08668d4ec769e9d79))
* **app:** Gradle skeleton, app shell and end-to-end runner skeleton ([#31](https://github.com/schaurian/taldro/issues/31)) ([67e7f2d](https://github.com/schaurian/taldro/commit/67e7f2d2b7489d16edf61c22a6e3b31f0c6f9478))


### Bug Fixes

* **api:** bound memory so no login flood or image can OOM the pod ([#41](https://github.com/schaurian/taldro/issues/41)) ([5838773](https://github.com/schaurian/taldro/commit/5838773ecfbc7593e1009780d488ac344831fe25))
* **api:** reject control characters in short text fields ([#37](https://github.com/schaurian/taldro/issues/37)) ([9e6f89b](https://github.com/schaurian/taldro/commit/9e6f89b5d3740f36ee7f802064606e2f9accd1d2))

## 0.1.0 (2026-09-11)


### Features

* **api:** crate skeleton with config, error shape, health endpoint ([#3](https://github.com/schaurian/taldro/issues/3)) ([fb2ba01](https://github.com/schaurian/taldro/commit/fb2ba01e531f0e92468f6480ea6edcfd22b053cc))
* **api:** initial migration, database module, readiness, test harness ([#5](https://github.com/schaurian/taldro/issues/5)) ([a523aff](https://github.com/schaurian/taldro/commit/a523aff9f4c5558416b3348495bfd7db9ffcf940))
* **api:** inventories with role-checked member extractor ([#10](https://github.com/schaurian/taldro/issues/10)) ([be04cbc](https://github.com/schaurian/taldro/commit/be04cbcf1d156d20f94f4c3882064fae86043883))
* **api:** items with tags, properties, nesting, listing and search ([#15](https://github.com/schaurian/taldro/issues/15)) ([c188716](https://github.com/schaurian/taldro/commit/c188716b6723ae8c5b7598084970d0e63843a896))
* **api:** members, invites, last-owner rules, account deletion ([#12](https://github.com/schaurian/taldro/issues/12)) ([b2198b4](https://github.com/schaurian/taldro/commit/b2198b44e155a4986cbe38c10c6103d92ed764e1))
* **api:** partial item updates with moves and cycle detection ([#17](https://github.com/schaurian/taldro/issues/17)) ([e5c8b66](https://github.com/schaurian/taldro/commit/e5c8b66eb000ad00a4466229442af174a7a93ce7))
* **api:** registration, login, device tokens, account endpoints ([#9](https://github.com/schaurian/taldro/issues/9)) ([502d4b5](https://github.com/schaurian/taldro/commit/502d4b5caaa390c7a8b4ead6bd9607f5fce4d2ca))


### Build

* **docker:** distroless image with cargo-chef, compose files, Schemathesis job ([#11](https://github.com/schaurian/taldro/issues/11)) ([9333a92](https://github.com/schaurian/taldro/commit/9333a92c9553a57f3c1a1df875793bab90e86e00))
