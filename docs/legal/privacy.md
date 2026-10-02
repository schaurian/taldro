# Privacy notice (draft) / Datenschutzerklärung (Entwurf)

*Draft of 2026-10-02 for issue #188. Not legal advice and not reviewed by a lawyer. Every `[[OWNER: …]]` is a
detail only the owner can give; nothing here may be published until each one is filled in. The facts below are
checked against the code and the cluster configuration of 2026-10-02; the "Sources" section at the end says where
each one comes from, so the notice can be kept true when the product changes.*

*The German text follows the English one. `[[OWNER: decide which language version is binding; usually the German
one for a provider in Germany]]`*

---

## English

### 1. Who is responsible

The controller for the processing described here (Art. 4(7) GDPR) is:

`[[OWNER: full name or company name, as in the Impressum]]`
`[[OWNER: postal address]]`
Email: `[[OWNER: privacy contact address, e.g. taldro@schauer.to or a privacy@ alias]]`

`[[OWNER: a data protection officer is only required from 20 people regularly processing personal data (§ 38
BDSG); if none is appointed, keep the next sentence]]` We have not appointed a data protection officer, because
the law does not require one for us. Write to the address above with any question about your data.

### 2. What this notice covers

This notice covers **taldro.com** (the website), **ui.taldro.com** (the web app), **api.taldro.com** (the server
both apps talk to) and the **taldro apps** while they are connected to taldro's own server.

If you run taldro on your own server, or use the app with a server someone else runs, that server's operator is
responsible for what it stores, and this notice does not apply to it. The app itself sends nothing to us in that
case: it talks only to the server you entered.

### 3. The website taldro.com

The website sets no cookies, runs no scripts and loads nothing from other servers: no fonts, no analytics, no
tracking. When you open it, our reverse proxy records a technical access log entry: your IP address, the time,
the page requested, the response status, the size and your browser's user-agent string. We need these entries to
keep the service running and secure, to find faults and to fend off attacks (Art. 6(1)(f) GDPR, our legitimate
interest in a working and secure service). The access logs are deleted after **31 days**.

The same access log is written for every request to the web app and to the server (sections 4 to 9).

### 4. Your account

To create an account you give us your **email address**, a **display name** and a **password**. We store the
email address, the display name, a one-way hash of the password (Argon2; we never store or see the password
itself), when the account was created and changed, and whether and when you confirmed your email address.

When you sign in we create an access token and store only its hash, its name, its kind, when it was created and
last used, and when it expires. API tokens you create yourself are stored the same way.

Registration is by invitation. An invite code records which inventory it is for, the role it grants, who created
it, how often it may be used and when it expires.

**Purpose and legal basis:** providing the account and the service you signed up for (Art. 6(1)(b) GDPR).

**How long:** until you delete your account. Expired tokens are deleted within an hour of expiring. You can delete
your account at any time under Account; this deletes the account, its tokens, its memberships and the invites it
created at once. If you are the only owner of an inventory, you first have to hand the inventory to another
owner or delete it.

### 5. Email

We send email only when it is needed to run your account: to confirm your email address, to reset your password,
and to confirm a change of email address. We send no newsletters and
no advertising. Each link in such a mail works once and expires; we store only a hash of it.

Mail is sent through **Proton AG**, Route de la Galaise 32, 1228 Plan-les-Ouates, Switzerland, whose SMTP service
receives the recipient address and the content of the mail. Switzerland has an adequacy decision of the European
Commission (Art. 45 GDPR). `[[OWNER: confirm a data processing agreement with Proton is in place (Proton's DPA for
business accounts)]]`

**Legal basis:** Art. 6(1)(b) GDPR.

### 6. Your inventories and photos

What you put into taldro is stored on our server: inventories, items, boxes, shelves and rooms, their names,
descriptions, properties, quantities, numbers, tags and codes (NFC, QR and barcodes), the photos you take or
upload, the trash, and who is a member of an inventory with which role. The members of an inventory see its
contents according to their role; nobody else does.

**Where:** in a PostgreSQL database, photos included, on servers of **Hetzner Online GmbH**, Industriestr. 25,
91710 Gunzenhausen, Germany, in its data centre park in **Falkenstein (Vogtland), Germany**. Hetzner processes the
data on our behalf (Art. 28 GDPR). `[[OWNER: confirm the Hetzner data processing agreement (AV-Vertrag) is
accepted in the Hetzner Console for the account that runs the cluster and the Storage Box]]`

**Purpose and legal basis:** providing the service (Art. 6(1)(b) GDPR).

**How long:** until you delete it. A thing you put in the trash is deleted for good after **30 days**, or earlier
when you empty the trash. Deleting an inventory deletes everything in it.

`[[OWNER: if businesses (Teams, Enterprise) store personal data of third parties in taldro, they are the
controller and taldro is their processor; decide whether to offer them a data processing agreement (AVV) and
link it here]]`

### 7. Search by meaning, duplicate hints and "where does this belong"

To find things by what you mean rather than the exact words, taldro turns the text of each item (its name,
description and properties) into numbers (an "embedding"). This runs **on our own server**, with an open model
that is part of taldro; the text is not sent to anyone. The embeddings are stored next to the item and deleted
with it. The duplicate hints on a new item and the suggestion of the box a new thing belongs in use the same
embeddings and also run only on our server.

**Legal basis:** Art. 6(1)(b) GDPR.

### 8. AI features: drafts from a photo, find by photo, Ask taldro

Three features use an external AI model, and only when you use them:

- **Draft from a photo:** the photo of a new item is sent to the AI provider, which suggests a name,
  description, properties and tags. You check and change the suggestion; nothing is saved until you save.
- **Find by photo:** the photo, together with up to about a dozen item names from the inventory you are searching
  (so the answer comes in the inventory's language), is sent to the AI provider, which describes what it sees;
  taldro then searches your inventory with that description on its own server. taldro does not store the photo.
- **Ask taldro:** your question is sent to the AI provider together with the items that may answer it (up to 40
  items' names, descriptions, places, quantities and dates) and the earlier turns of the same conversation (up to
  the last 20). Spoken questions are turned into text on your phone; no audio leaves the device, and spoken
  answers are also produced on the device.

The provider is **Anthropic, PBC**, 548 Market Street, PMB 90375, San Francisco, CA 94104, USA, through its
commercial API. Under Anthropic's commercial terms the data is processed on our behalf, is not used to train its
models, and is deleted by Anthropic within **30 days**; only content Anthropic's systems flag as violating its usage
policy may be kept longer (up to 2 years) to enforce that policy. Data is transferred to the USA on the basis of
`[[OWNER: check and name the transfer basis: the EU-U.S. Data Privacy Framework if Anthropic is listed at
dataprivacyframework.gov, otherwise the EU standard contractual clauses (Art. 46(2)(c) GDPR) in Anthropic's data
processing addendum; confirm the addendum applies to the account]]`.

Please do not photograph or ask about things you do not want a third party to see, such as documents with
personal data of others.

**What taldro stores:** the Ask taldro conversations, so that follow-up questions work on every device, for
**30 days after the conversation was last used**; you can delete a conversation, or all of them, at any time.
For every AI action taldro records a usage entry: who used it, in which inventory, the kind of action, the
provider and model, the number of tokens, the cost and the time, never the photo, the question or the answer.
These entries are how allowances are counted and AI costs are accounted for. When you delete your account the
entry loses its link to your account and keeps only a random identifier. `[[OWNER: decide how long usage entries
are kept; today they are kept without a time limit. A limit such as 10 years if they back invoices (§ 147 AO,
§ 257 HGB), otherwise e.g. 2 years, is easier to defend]]`

Drafts from a photo can be switched off in the settings; the other two run only when you start them.

**Legal basis:** Art. 6(1)(b) GDPR, because you start each AI action as part of the service.

### 9. Printing labels

If you connect a label printer, a small program (taldro-print) runs on a computer of yours and fetches print
jobs from our server. A print job is a PDF with the label: the QR link, the number and the item's name. The PDF
is deleted as soon as the label is printed, fails or is cancelled. The record of the job (its state, times, the
reason a job failed and who asked for it) is kept for **30 days** so the printer's settings can show it, then
deleted. A paired printer program can fetch only its own print jobs; it cannot read your inventory.

Labels you print from the browser, without a paired printer, are not stored by taldro.

**Legal basis:** Art. 6(1)(b) GDPR.

### 10. Plans

If you use a paid plan, we store the plan key you entered and the plan it grants (plan, seats, item limit, the
licensee's name, the period). `[[OWNER: once paid plans are sold: who sells them (a merchant of record such as
Paddle, or invoices by hand), what billing data is processed, by whom, and how long invoices are kept (10 years,
§ 147 AO)]]`

**Legal basis:** Art. 6(1)(b) GDPR; invoices also Art. 6(1)(c) GDPR.

### 11. Cookies and storage in your browser

The web app sets **one cookie**, `__Host-taldro_session`. It keeps you signed in: it holds your access token,
encrypted so that neither the page nor anyone else can read it, and it is sent only to ui.taldro.com. It expires
after **30 days**, or when you close the browser if you sign in without "stay signed in", and is deleted when you
sign out.

The web app also remembers a few settings in your browser's local storage: whether drafts from photos start by
themselves, whether a label prints when you save an item, the inventory you last opened, and which photos of an
interrupted import are still to be sent. These never leave your browser.

The cookie and these settings are strictly necessary to provide the service you asked for, so they need no
consent (§ 25(2) no. 2 TDDDG). There are **no tracking, analytics or advertising cookies**, and neither the
website nor the web app loads anything from other servers.

### 12. The apps

The apps use the camera only to take photos and scan codes, NFC only to read and write tags, and the microphone
only while you speak a question, recognised on the phone itself. They contain no analytics, advertising or crash
reporting libraries. `[[OWNER: when the apps are in Google Play and the App Store: the stores process download
and payment data as their own controllers; add a sentence linking their privacy notices]]`

### 13. Backups

To protect your data against loss, the whole database is backed up **every hour**, encrypted (restic), to a
**Hetzner Storage Box** `[[OWNER: confirm the Storage Box's location, Falkenstein or Helsinki, in the Hetzner
Robot/Console]]`. We keep hourly backups for a day, daily ones for a week, weekly ones for four weeks and monthly
ones for **12 months**. Data you delete therefore stays in the backups until they age out, at most 12 months, and
is used only to restore the service after a loss.

**Legal basis:** Art. 6(1)(f) GDPR, our legitimate interest, and yours, in not losing your data.

### 14. Who receives data

Only the processors named above: Hetzner (hosting and backups), Proton (email) and Anthropic (the AI features,
only when you use them). We do not sell data and do not pass it to anyone else, unless the law obliges us to.

### 15. Your rights

You have the right to access your data (Art. 15 GDPR), to have it corrected (Art. 16), deleted (Art. 17) or its
processing restricted (Art. 18), and to receive it in a portable format (Art. 20): an inventory's export
gives you an inventory with its items and photos as one file at any time. Where we rely on our legitimate
interest (Art. 6(1)(f)), you may **object** to the processing on grounds relating to your particular situation
(Art. 21). Write to the address in section 1.

You also have the right to lodge a complaint with a supervisory authority (Art. 77 GDPR), for example the one
responsible for us: `[[OWNER: the data protection authority of the owner's federal state, with its address]]`.

### 16. Changes

We change this notice when taldro changes. The current version is always at
`[[OWNER: URL, e.g. https://taldro.com/privacy]]`.

Last updated: `[[OWNER: date of publication]]`

---

## Deutsch

### 1. Verantwortlicher

Verantwortlich für die hier beschriebene Verarbeitung (Art. 4 Nr. 7 DSGVO) ist:

`[[OWNER: vollständiger Name bzw. Firma, wie im Impressum]]`
`[[OWNER: Postanschrift]]`
E-Mail: `[[OWNER: Datenschutz-Kontaktadresse]]`

`[[OWNER: ein Datenschutzbeauftragter ist erst ab 20 Personen nötig, die ständig personenbezogene Daten
verarbeiten (§ 38 BDSG); ist keiner benannt, den nächsten Satz behalten]]` Einen Datenschutzbeauftragten haben
wir nicht benannt, weil das Gesetz es für uns nicht verlangt. Fragen zu Ihren Daten richten Sie bitte an die
Adresse oben.

### 2. Geltungsbereich

Diese Erklärung gilt für **taldro.com** (die Website), **ui.taldro.com** (die Web-App), **api.taldro.com** (den
Server, mit dem beide Apps sprechen) und die **taldro-Apps**, solange sie mit taldros eigenem Server verbunden
sind.

Wenn Sie taldro auf einem eigenen Server betreiben oder die App mit dem Server eines anderen nutzen, ist dessen
Betreiber für die dort gespeicherten Daten verantwortlich; diese Erklärung gilt dafür nicht. Die App selbst sendet
uns in diesem Fall nichts: Sie spricht nur mit dem Server, den Sie eingetragen haben.

### 3. Die Website taldro.com

Die Website setzt keine Cookies, führt keine Skripte aus und lädt nichts von fremden Servern: keine Schriften,
keine Statistik, kein Tracking. Beim Aufruf schreibt unser Reverse Proxy einen technischen Zugriffslog-Eintrag:
Ihre IP-Adresse, die Uhrzeit, die aufgerufene Seite, den Antwortstatus, die Größe und die Kennung Ihres Browsers
(User-Agent). Wir brauchen diese Einträge, um den Dienst betriebsfähig und sicher zu halten, Fehler zu finden und
Angriffe abzuwehren (Art. 6 Abs. 1 lit. f DSGVO, unser berechtigtes Interesse an einem funktionierenden und
sicheren Dienst). Die Zugriffslogs werden nach **31 Tagen** gelöscht.

Derselbe Zugriffslog entsteht bei jeder Anfrage an die Web-App und den Server (Abschnitte 4 bis 9).

### 4. Ihr Konto

Für ein Konto geben Sie uns Ihre **E-Mail-Adresse**, einen **Anzeigenamen** und ein **Passwort**. Wir speichern
die E-Mail-Adresse, den Anzeigenamen, einen Einweg-Hash des Passworts (Argon2; das Passwort selbst speichern und
sehen wir nie), wann das Konto angelegt und geändert wurde und ob und wann Sie Ihre E-Mail-Adresse bestätigt
haben.

Bei der Anmeldung erzeugen wir ein Zugangstoken und speichern davon nur den Hash, den Namen, die Art, wann es
erstellt und zuletzt benutzt wurde und wann es abläuft. Selbst erstellte API-Tokens werden ebenso gespeichert.

Die Registrierung erfolgt auf Einladung. Ein Einladungscode hält fest, für welches Inventar er gilt, welche Rolle
er vergibt, wer ihn erstellt hat, wie oft er benutzt werden darf und wann er abläuft.

**Zweck und Rechtsgrundlage:** Bereitstellung des Kontos und des Dienstes, für den Sie sich angemeldet haben
(Art. 6 Abs. 1 lit. b DSGVO).

**Speicherdauer:** bis Sie Ihr Konto löschen. Abgelaufene Tokens werden innerhalb einer Stunde nach Ablauf
gelöscht. Sie können Ihr Konto jederzeit unter „Konto" löschen; dabei werden das Konto, seine Tokens, seine
Mitgliedschaften und die von ihm erstellten Einladungen sofort gelöscht. Sind Sie alleiniger Eigentümer eines
Inventars, müssen Sie es vorher einem anderen Eigentümer übergeben oder löschen.

### 5. E-Mail

Wir senden E-Mails nur, wenn es für Ihr Konto nötig ist: zur Bestätigung Ihrer E-Mail-Adresse, zum Zurücksetzen
des Passworts, und zur Bestätigung einer neuen E-Mail-Adresse.
Keine Newsletter, keine Werbung. Jeder Link in einer solchen Mail funktioniert einmal und läuft ab; wir speichern
nur seinen Hash.

Der Versand läuft über **Proton AG**, Route de la Galaise 32, 1228 Plan-les-Ouates, Schweiz, deren SMTP-Dienst
die Empfängeradresse und den Inhalt der Mail erhält. Für die Schweiz besteht ein Angemessenheitsbeschluss der
Europäischen Kommission (Art. 45 DSGVO). `[[OWNER: Auftragsverarbeitungsvertrag mit Proton bestätigen]]`

**Rechtsgrundlage:** Art. 6 Abs. 1 lit. b DSGVO.

### 6. Ihre Inventare und Fotos

Was Sie in taldro eintragen, liegt auf unserem Server: Inventare, Gegenstände, Kisten, Regale und Räume, deren
Namen, Beschreibungen, Eigenschaften, Mengen, Nummern, Tags und Codes (NFC, QR und Barcodes), die Fotos, die Sie
aufnehmen oder hochladen, der Papierkorb, und wer mit welcher Rolle Mitglied eines Inventars ist. Die Mitglieder
eines Inventars sehen dessen Inhalt entsprechend ihrer Rolle; sonst niemand.

**Wo:** in einer PostgreSQL-Datenbank, Fotos eingeschlossen, auf Servern der **Hetzner Online GmbH**,
Industriestr. 25, 91710 Gunzenhausen, im Rechenzentrumspark **Falkenstein (Vogtland), Deutschland**. Hetzner
verarbeitet die Daten in unserem Auftrag (Art. 28 DSGVO). `[[OWNER: bestätigen, dass der
Auftragsverarbeitungsvertrag in der Hetzner Console für das Konto akzeptiert ist, das den Cluster und die
Storage Box betreibt]]`

**Zweck und Rechtsgrundlage:** Bereitstellung des Dienstes (Art. 6 Abs. 1 lit. b DSGVO).

**Speicherdauer:** bis Sie es löschen. Was im Papierkorb liegt, wird nach **30 Tagen** endgültig gelöscht, oder
früher, wenn Sie den Papierkorb leeren. Wird ein Inventar gelöscht, wird alles darin gelöscht.

`[[OWNER: speichern Unternehmen (Teams, Enterprise) personenbezogene Daten Dritter in taldro, sind sie
Verantwortliche und taldro ist ihr Auftragsverarbeiter; entscheiden, ob ein AV-Vertrag angeboten wird, und hier
verlinken]]`

### 7. Suche nach Bedeutung, Duplikat-Hinweise und „Wo gehört das hin"

Damit Sie Dinge nach dem finden, was Sie meinen, und nicht nur nach dem genauen Wortlaut, wandelt taldro den Text
jedes Gegenstands (Name, Beschreibung, Eigenschaften) in Zahlen um (ein „Embedding"). Das geschieht **auf unserem
eigenen Server** mit einem offenen Modell, das Teil von taldro ist; der Text wird an niemanden gesendet. Die
Embeddings liegen beim Gegenstand und werden mit ihm gelöscht. Die Duplikat-Hinweise beim Anlegen und der
Vorschlag, in welche Kiste ein neuer Gegenstand gehört, nutzen dieselben Embeddings und laufen ebenfalls nur auf
unserem Server.

**Rechtsgrundlage:** Art. 6 Abs. 1 lit. b DSGVO.

### 8. KI-Funktionen: Entwurf aus einem Foto, Suche per Foto, „Frag taldro"

Drei Funktionen nutzen ein externes KI-Modell, und nur, wenn Sie sie verwenden:

- **Entwurf aus einem Foto:** Das Foto eines neuen Gegenstands wird an den KI-Anbieter gesendet, der Name,
  Beschreibung, Eigenschaften und Tags vorschlägt. Sie prüfen und ändern den Vorschlag; gespeichert wird erst,
  wenn Sie speichern.
- **Suche per Foto:** Das Foto wird zusammen mit etwa einem Dutzend Gegenstandsnamen aus dem durchsuchten
  Inventar (damit die Antwort in dessen Sprache kommt) an den KI-Anbieter gesendet, der beschreibt, was er sieht;
  taldro durchsucht Ihr Inventar mit dieser Beschreibung dann auf dem eigenen Server. taldro speichert das Foto
  nicht.
- **Frag taldro:** Ihre Frage wird zusammen mit den Gegenständen, die sie beantworten könnten (Namen,
  Beschreibungen, Orte, Mengen und Daten von bis zu 40 Gegenständen), und den bisherigen Runden desselben
  Gesprächs (bis zu den letzten 20) an den KI-Anbieter gesendet. Gesprochene Fragen werden auf dem Telefon in Text
  umgewandelt; kein Ton verlässt das Gerät, und auch gesprochene Antworten entstehen auf dem Gerät.

Anbieter ist **Anthropic, PBC**, 548 Market Street, PMB 90375, San Francisco, CA 94104, USA, über seine
kommerzielle Schnittstelle (API). Nach Anthropics kommerziellen Bedingungen werden die Daten in unserem Auftrag
verarbeitet, nicht zum Training der Modelle verwendet und von Anthropic innerhalb von **30 Tagen** gelöscht; nur
Inhalte, die Anthropics Systeme als Verstoß gegen die Nutzungsrichtlinien markieren, können zu deren Durchsetzung
länger (bis zu 2 Jahre) aufbewahrt werden. Die Übermittlung in die USA erfolgt auf Grundlage
`[[OWNER: prüfen und benennen: EU-U.S. Data Privacy Framework, falls Anthropic auf dataprivacyframework.gov
gelistet ist, sonst die EU-Standardvertragsklauseln (Art. 46 Abs. 2 lit. c DSGVO) in Anthropics Data Processing
Addendum; bestätigen, dass das Addendum für das Konto gilt]]`.

Bitte fotografieren oder erfragen Sie nichts, was kein Dritter sehen soll, etwa Dokumente mit personenbezogenen
Daten anderer.

**Was taldro speichert:** die Gespräche mit „Frag taldro", damit Folgefragen auf jedem Gerät funktionieren, bis
**30 Tage nach ihrer letzten Nutzung**; Sie können ein Gespräch oder alle jederzeit löschen. Für jede KI-Aktion
schreibt taldro einen Nutzungseintrag: wer sie genutzt hat, in welchem Inventar, die Art der Aktion, Anbieter und
Modell, die Zahl der Tokens, die Kosten und die Uhrzeit, nie das Foto, die Frage oder die Antwort. Mit diesen
Einträgen werden Kontingente gezählt und KI-Kosten abgerechnet. Löschen Sie Ihr Konto, verliert der Eintrag den
Bezug zu Ihrem Konto und behält nur eine zufällige Kennung. `[[OWNER: Aufbewahrungsdauer der Nutzungseinträge
festlegen; heute unbefristet. Etwa 10 Jahre, wenn sie Rechnungen belegen (§ 147 AO, § 257 HGB), sonst z. B. 2
Jahre]]`

Entwürfe aus Fotos lassen sich in den Einstellungen abschalten; die beiden anderen Funktionen laufen nur, wenn Sie
sie starten.

**Rechtsgrundlage:** Art. 6 Abs. 1 lit. b DSGVO, weil Sie jede KI-Aktion als Teil des Dienstes auslösen.

### 9. Etiketten drucken

Wenn Sie einen Etikettendrucker verbinden, läuft ein kleines Programm (taldro-print) auf einem Ihrer Rechner und
holt Druckaufträge von unserem Server. Ein Druckauftrag ist ein PDF mit dem Etikett: dem QR-Link, der Nummer und
dem Namen des Gegenstands. Das PDF wird gelöscht, sobald das Etikett gedruckt, fehlgeschlagen oder abgebrochen
ist. Der Eintrag über den Auftrag (Status, Zeiten, Grund eines Fehlschlags, wer ihn ausgelöst hat) bleibt **30
Tage** für die Druckereinstellungen erhalten und wird dann gelöscht. Ein gekoppeltes Druckprogramm kann nur seine
eigenen Aufträge abholen; Ihr Inventar kann es nicht lesen.

Etiketten, die Sie ohne gekoppelten Drucker aus dem Browser drucken, speichert taldro nicht.

**Rechtsgrundlage:** Art. 6 Abs. 1 lit. b DSGVO.

### 10. Tarife

Nutzen Sie einen bezahlten Tarif, speichern wir den eingegebenen Tarifschlüssel und was er gewährt (Tarif,
Plätze, Gegenstandsgrenze, Name des Lizenznehmers, Laufzeit). `[[OWNER: sobald Tarife verkauft werden: wer
verkauft (Merchant of Record wie Paddle oder Rechnung von Hand), welche Zahlungsdaten wer verarbeitet, und wie
lange Rechnungen aufbewahrt werden (10 Jahre, § 147 AO)]]`

**Rechtsgrundlage:** Art. 6 Abs. 1 lit. b DSGVO; Rechnungen zusätzlich Art. 6 Abs. 1 lit. c DSGVO.

### 11. Cookies und Speicher im Browser

Die Web-App setzt **ein einziges Cookie**, `__Host-taldro_session`. Es hält Sie angemeldet: Es enthält Ihr
Zugangstoken, so verschlüsselt, dass weder die Seite noch sonst jemand es lesen kann, und wird nur an
ui.taldro.com gesendet. Es läuft nach **30 Tagen** ab, oder beim Schließen des Browsers, wenn Sie sich ohne
„angemeldet bleiben" anmelden, und wird beim Abmelden gelöscht.

Außerdem merkt sich die Web-App einige Einstellungen im lokalen Speicher Ihres Browsers: ob Entwürfe aus Fotos von
selbst starten, ob beim Speichern ein Etikett gedruckt wird, welches Inventar Sie zuletzt geöffnet hatten und
welche Fotos eines unterbrochenen Imports noch zu senden sind. Diese Angaben verlassen Ihren Browser nie.

Das Cookie und diese Einstellungen sind unbedingt erforderlich, um den von Ihnen gewünschten Dienst
bereitzustellen, und brauchen daher keine Einwilligung (§ 25 Abs. 2 Nr. 2 TDDDG). Es gibt **keine Tracking-,
Statistik- oder Werbe-Cookies**, und weder die Website noch die Web-App lädt etwas von fremden Servern.

### 12. Die Apps

Die Apps nutzen die Kamera nur für Fotos und zum Scannen von Codes, NFC nur zum Lesen und Beschreiben von Tags und
das Mikrofon nur, während Sie eine Frage sprechen, die auf dem Telefon selbst erkannt wird. Sie enthalten keine
Bibliotheken für Statistik, Werbung oder Absturzberichte. `[[OWNER: sobald die Apps in Google Play und im App
Store sind: die Stores verarbeiten Download- und Zahlungsdaten als eigene Verantwortliche; einen Satz mit Link auf
deren Datenschutzerklärungen ergänzen]]`

### 13. Datensicherung

Zum Schutz vor Datenverlust wird die gesamte Datenbank **stündlich** verschlüsselt (restic) auf eine **Hetzner
Storage Box** gesichert `[[OWNER: Standort der Storage Box bestätigen, Falkenstein oder Helsinki]]`. Wir behalten
stündliche Sicherungen einen Tag, tägliche eine Woche, wöchentliche vier Wochen und monatliche **12 Monate**.
Gelöschte Daten bleiben daher in den Sicherungen, bis diese auslaufen, höchstens 12 Monate, und werden nur
verwendet, um den Dienst nach einem Verlust wiederherzustellen.

**Rechtsgrundlage:** Art. 6 Abs. 1 lit. f DSGVO, unser und Ihr berechtigtes Interesse, keine Daten zu verlieren.

### 14. Empfänger

Nur die oben genannten Auftragsverarbeiter: Hetzner (Hosting und Sicherungen), Proton (E-Mail) und Anthropic (die
KI-Funktionen, nur wenn Sie sie nutzen). Wir verkaufen keine Daten und geben sie an niemanden sonst weiter, außer
wir sind gesetzlich dazu verpflichtet.

### 15. Ihre Rechte

Sie haben das Recht auf Auskunft (Art. 15 DSGVO), Berichtigung (Art. 16), Löschung (Art. 17), Einschränkung der
Verarbeitung (Art. 18) und Datenübertragbarkeit (Art. 20): Der Export eines Inventars gibt Ihnen jederzeit ein
Inventar mit seinen Gegenständen und Fotos als eine Datei. Soweit wir uns auf unser berechtigtes Interesse stützen
(Art. 6 Abs. 1 lit. f), können Sie aus Gründen, die sich aus Ihrer besonderen Situation ergeben,
**widersprechen** (Art. 21). Schreiben Sie an die Adresse in Abschnitt 1.

Sie haben außerdem das Recht, sich bei einer Datenschutz-Aufsichtsbehörde zu beschweren (Art. 77 DSGVO), etwa
bei der für uns zuständigen: `[[OWNER: Aufsichtsbehörde des Bundeslands des Inhabers, mit Anschrift]]`.

### 16. Änderungen

Wir passen diese Erklärung an, wenn sich taldro ändert. Die aktuelle Fassung steht immer unter
`[[OWNER: URL, z. B. https://taldro.com/privacy]]`.

Stand: `[[OWNER: Datum der Veröffentlichung]]`

---

## Sources (for whoever keeps this notice true; not to be published)

| Statement | Where it is checked |
|---|---|
| Account fields, password hash | `api/migrations/0001_init.sql` (`users`), `0003_auth_email_tokens.sql`; Argon2 in `api/src/auth/password.rs` |
| Account deletion and the last-owner rule | API design §5 (`DELETE /me`) |
| Expired tokens and stale threads swept hourly | `api/src/tasks.rs` |
| Trash purged after 30 days, threads after 30 days | `api/src/config.rs` (`TALDRO_TRASH_RETENTION_DAYS`, `TALDRO_AI_THREAD_RETENTION_DAYS`, both default 30; prod sets both to 30 in k8s `apps/taldro-prod/application.yaml`) |
| Photos in the database, Hetzner Falkenstein | CNPG cluster in k8s `clusters/main-ha/apps/taldro-prod/`; `clusters/main-ha/terraform/variables.tf` (`fsn1`) |
| Hourly restic backup, 24/7/4/12 retention, Storage Box | k8s `clusters/main-ha/apps/k8up-schedules/taldro-prod-{schedule,repo}.yaml` |
| Access logs, 31 days | k8s `apps/traefik/application.yaml` (`accessLog`), `apps/loki/values.yaml` (`retention_period: 744h`) |
| Mail via Proton SMTP | k8s `apps/taldro-prod/application.yaml` (`smtp.protonmail.ch`) |
| AI provider and model | k8s `apps/taldro-prod/application.yaml` (`claude-sonnet-5`, Anthropic) |
| What Ask taldro and find by photo send | AI design "Ask taldro"; find-by-photo design "Privacy" |
| Anthropic's 30-day deletion | privacy.claude.com, "How long do you store my organization's data?" (read 2026-10-02) |
| `ai_usage` columns, anonymised on account deletion | `api/migrations/0006_ai_usage.sql`, `0015_ai_usage_spender.sql` |
| Embeddings in process | `api/Cargo.toml` (candle), `api/src/ai/embed/`; placement and duplicate designs ("no provider") |
| Print PDF dropped on finish, job row 30 days | `api/migrations/0016_label_printers.sql`, `api/src/printing/sweep.rs` |
| The one cookie and its lifetime | `ui/server/src/session.rs`; web design §5.2 |
| Local storage keys | `ui/web/src/ai/prefs.ts`, `routes/printers/printPrefs.ts`, `components/Providers.tsx`, `routes/inventories/pendingPhotos.ts` |
| On-device speech | AI design "Ask taldro"; `app/shared/src/androidMain/.../SpeechRecogniser.android.kt` |
| No analytics or crash reporting | no such dependency in `app/`, `ui/web/package.json`, `api/Cargo.toml` (checked 2026-10-02) |

**Fixed 2026-10-02:** the apps' Settings sentence used to say "Nothing is stored there", which was not true for
Anthropic. It now reads "Photos and questions are sent to Anthropic to draft items and answer questions. Anthropic
deletes them within 30 days and does not train on them." (`ui/web/src/ai/copy.ts::privacyCopy`, Android
`AiCopy.privacy`), matching this notice; on a self-hoster's own endpoint it says what is kept depends on that
endpoint. Training source: privacy.claude.com, "Is my data used for model training?" (read 2026-10-02).
