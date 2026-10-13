# Datenschutzerklärung / Privacy notice

*Die deutsche Fassung ist verbindlich. Die englische Fassung ist eine Übersetzung zur Information.*
*The German version is binding. The English version is a translation provided for convenience.*

Stand / Last updated: 13. Oktober 2026 / 13 October 2026

---

## Deutsch

### 1. Verantwortlicher

Verantwortlich für die Verarbeitung personenbezogener Daten in taldro (Art. 4 Nr. 7 DSGVO) ist:

Florian Schauer
Sudetenring 50
94234 Viechtach
Deutschland

E-Mail: taldro@schauer.to

Einen Datenschutzbeauftragten haben wir nicht benannt, da keine gesetzliche Pflicht dazu besteht (Art. 37 DSGVO,
§ 38 BDSG). Fragen zu Ihren Daten und Anträge auf Ausübung Ihrer Rechte richten Sie bitte an die oben genannte
E-Mail-Adresse oder Postanschrift.

### 2. Geltungsbereich

Diese Erklärung gilt für

- die Website **taldro.com**,
- die Web-App unter **ui.taldro.com**,
- den Server unter **api.taldro.com**, mit dem die Web-App, die taldro-Apps für Android und iOS und das
  Druckprogramm taldro-print sprechen, und
- die **taldro-Apps**, solange sie mit unserem Server (api.taldro.com) verbunden sind.

taldro kann auch auf eigenen Servern betrieben werden. Nutzen Sie die App oder die Web-App mit einem Server, den
jemand anderes betreibt, ist dessen Betreiber für die dort verarbeiteten Daten verantwortlich; diese Erklärung
gilt dafür nicht, und die App sendet uns in diesem Fall nichts.

### 3. Die Website taldro.com

Die Website setzt keine Cookies, führt kein JavaScript aus und lädt keine Inhalte von fremden Servern (die
Schrift wird von unserem eigenen Server ausgeliefert). Es gibt keine Statistik, kein Tracking und keine Werbung.

Beim Aufruf jeder Seite verarbeitet unser Server zwangsläufig Ihre IP-Adresse, um die Seite an Sie ausliefern zu
können. Zu jeder Anfrage wird außerdem ein Eintrag im Zugriffsprotokoll gespeichert (siehe Abschnitt 4).

### 4. Zugriffs- und Fehlerprotokolle (alle Dienste)

Bei jeder Anfrage an taldro.com und seine Subdomains (u. a. ui.taldro.com, api.taldro.com und unsere
Testumgebungen) speichert unser Reverse Proxy einen Protokolleintrag mit: Ihrer **IP-Adresse** und dem Quellport,
Datum und Uhrzeit, dem aufgerufenen Host, der Anfragemethode, dem aufgerufenen Pfad einschließlich etwaiger
URL-Parameter (bei Links aus unseren E-Mails und Einladungslinks also auch des darin enthaltenen Codes), dem
Protokoll, der TLS-Version und dem Verschlüsselungsverfahren, dem Antwortstatus, der übertragenen Datenmenge, der
Bearbeitungsdauer und dem internen Dienst, der die Anfrage beantwortet hat. Die Kennung Ihres Browsers
(User-Agent), die zuvor besuchte Seite (Referrer) und andere Anfrage-Header werden nicht protokolliert. Daneben schreiben unsere Server technische Fehler- und
Betriebsprotokolle; diese können interne Kennungen (z. B. von Konten, Inventaren oder Gegenständen) und in
Fehlerfällen kurze Ausschnitte verarbeiteter Inhalte enthalten.

Für einige Funktionen (etwa die Registrierung, das Versenden von E-Mails zum Bestätigen der Adresse oder zum
Zurücksetzen des Passworts, das Einlösen von Tarifschlüsseln, das Koppeln eines Druckers oder die KI-Funktionen)
begrenzen wir die Zahl der Anfragen je IP-Adresse bzw. Netz oder je Konto. Die dafür nötigen Zähler (die IP-Adresse
bzw. das Netz oder die Kennung des Kontos mit den Zeitpunkten der letzten Versuche) werden nur im Arbeitsspeicher
gehalten und nie dauerhaft gespeichert; ein Versuch zählt höchstens eine Stunde, und
alle Zähler werden spätestens beim nächsten Neustart des Servers verworfen.

**Zweck:** Betrieb, Stabilität und Sicherheit des Dienstes, Fehlersuche, Abwehr und Aufklärung von Angriffen und
Missbrauch.
**Rechtsgrundlage:** Art. 6 Abs. 1 lit. f DSGVO. Unser berechtigtes Interesse liegt in einem funktionierenden und
sicheren Dienst.
**Speicherdauer:** Die Protokolle werden nach **31 Tagen** automatisch gelöscht.

### 5. Ihr Konto

Die Registrierung ist nur mit einer Einladung möglich. Für ein Konto geben Sie Ihre **E-Mail-Adresse**, einen
**Anzeigenamen** und ein **Passwort** an. Wir speichern die E-Mail-Adresse, den Anzeigenamen, einen
nicht umkehrbaren Hash des Passworts (Argon2; das Passwort selbst speichern wir nicht), den Zeitpunkt der
Anlage und letzten Änderung des Kontos, ob und wann Sie Ihre E-Mail-Adresse bestätigt haben, einen Zähler für
Passwort-Zurücksetzungen und den Zeitpunkt Ihres letzten Imports.

Wenn Sie sich anmelden, erzeugen wir ein Zugangstoken. Gespeichert werden davon nur ein Hash, ein Name (z. B. für
das Gerät), die Art, der Erstellungszeitpunkt und der Zeitpunkt der letzten Nutzung. Eine Anmeldung hat derzeit
kein Ablaufdatum auf dem Server: Sie besteht, bis Sie sich abmelden, sie in den Kontoeinstellungen unter „Devices
and tokens" beenden, Ihr Passwort ändern (dann enden Ihre anderen Anmeldungen) oder zurücksetzen (dann enden alle)
oder Ihr Konto löschen. API-Tokens, die Sie selbst erstellen, werden ebenso gespeichert, auf Wunsch mit
Ablaufdatum.

Eine Einladung hält fest, für welches Inventar sie gilt, welche Rolle sie vergibt, wer sie erstellt hat, wie oft
sie genutzt werden darf und wurde und wann sie abläuft. Mitgliedschaften halten fest, wer mit welcher Rolle
(Eigentümer, Bearbeiter, Betrachter) seit wann Mitglied eines Inventars ist. Alle anderen Mitglieder eines
Inventars, gleich welcher Rolle, sehen in der Mitgliederliste Ihren Anzeigenamen, Ihre **E-Mail-Adresse**, Ihre
Rolle und Ihr Beitrittsdatum.

**Zweck und Rechtsgrundlage:** Bereitstellung des Kontos und des Dienstes (Art. 6 Abs. 1 lit. b DSGVO).
**Speicherdauer:** bis zur Löschung Ihres Kontos; Anmeldungen bis zu ihrem Ende wie oben beschrieben.
API-Tokens mit Ablaufdatum werden innerhalb einer Stunde nach Ablauf gelöscht.

**Konto löschen:** Sie können Ihr Konto jederzeit in den Kontoeinstellungen löschen. Dabei werden sofort gelöscht:
Ihr Konto, Ihre Anmeldungen und API-Tokens, Ihre Mitgliedschaften, die von Ihnen erstellten Einladungen, Ihre
offenen E-Mail-Links, Ihre eingelösten Tarifschlüssel und Ihre Gespräche mit „Frag taldro". Sind Sie alleiniger
Eigentümer eines Inventars, müssen Sie das Inventar vorher einem anderen Eigentümer übertragen oder löschen.
Inhalte, die Sie in gemeinsam genutzte Inventare eingetragen haben, gehören zum Inventar und bleiben dort
erhalten. Wo Datensätze nur auf Ihr Konto verweisen (z. B. „erstellt von" bei gekoppelten Druckprogrammen oder
Druckaufträgen), wird dieser Verweis entfernt. Zur KI-Nutzungsstatistik siehe Abschnitt 9.6,
zu Datensicherungen Abschnitt 14.

### 6. E-Mail

**Systemmails.** Wir senden E-Mails nur, wenn es für Ihr Konto nötig ist: zur Bestätigung Ihrer E-Mail-Adresse,
zum Zurücksetzen Ihres Passworts und zur Bestätigung einer neuen E-Mail-Adresse. Keine Newsletter, keine Werbung.
Jeder Link in einer solchen Mail ist nur einmal gültig und läuft ab; wir speichern nur einen Hash des Links, die
Art der Mail, bei einer Adressänderung die neue Adresse sowie Erstellungs-, Ablauf- und Nutzungszeitpunkt.
Diese Einträge werden spätestens 7 Tage nach Ablauf gelöscht. Rechtsgrundlage: Art. 6 Abs. 1 lit. b DSGVO.

**Kontakt per E-Mail.** Wenn Sie uns an taldro@schauer.to schreiben (etwa mit Fragen oder um eine Einladung zu
erbitten), verarbeiten wir Ihre Adresse, Ihren Namen, soweit angegeben, und den Inhalt Ihrer Nachricht, um Ihre
Anfrage zu beantworten; eine Einladung schicken wir Ihnen per E-Mail. Rechtsgrundlage: Art. 6 Abs. 1 lit. b DSGVO,
soweit Ihre Anfrage Ihr Konto betrifft oder auf eine Nutzung von taldro gerichtet ist, im Übrigen Art. 6 Abs. 1
lit. f DSGVO (unser berechtigtes Interesse an der Beantwortung von Anfragen). Wir löschen die Korrespondenz, wenn
sie erledigt ist. Nur soweit eine Nachricht steuer- oder handelsrechtlich aufzubewahren ist (§ 147 AO, § 257 HGB),
bewahren wir sie bis zum Ende der gesetzlichen Frist auf (Art. 6 Abs. 1 lit. c DSGVO).

**Dienstleister.** Versand und Empfang der E-Mails laufen über **Proton AG**, Route de la Galaise 32,
1228 Plan-les-Ouates, Schweiz, die in unserem Auftrag tätig ist. Proton erhält dabei die
Empfänger- bzw. Absenderadresse und den Inhalt der Mail. Für die Schweiz besteht ein Angemessenheitsbeschluss der
EU-Kommission (Art. 45 DSGVO).

### 7. Ihre Inventare und Fotos

Was Sie in taldro eintragen, speichern wir auf unserem Server: Inventare, Gegenstände, Kisten, Regale und Räume
mit Namen, Beschreibungen, Eigenschaften, Mengen, Nummern, Tags und Codes (NFC, QR, Barcodes), Fotos (samt
Vorschaubild) und den Papierkorb.

Die Web-App und die Apps verkleinern ein Foto vor dem Hochladen und speichern es dabei neu als JPEG; die
Metadaten der Kamera (z. B. GPS-Standort, Gerät, Seriennummer) werden dabei nicht übernommen. Fotos, die auf
anderem Weg zu uns gelangen (etwa über die Programmierschnittstelle mit einem API-Token oder in einer
Importdatei), speichern wir so, wie sie ankommen, also einschließlich etwa enthaltener Metadaten.

Bitte beachten Sie: Ihre Einträge und Fotos können personenbezogene Daten enthalten, auch über andere
Menschen (z. B. Personen auf einem Foto). Speichern Sie
nur, was Sie speichern dürfen.

Die Mitglieder eines Inventars sehen dessen Inhalt entsprechend ihrer Rolle; andere Nutzer von taldro sehen ihn
nicht. Als Betreiber haben wir technisch Zugriff auf die gespeicherten Daten; wir nutzen ihn nur für den
Betrieb des Dienstes.

**Wo:** in einer PostgreSQL-Datenbank (Fotos eingeschlossen) auf Servern der **Hetzner Online GmbH**,
Industriestr. 25, 91710 Gunzenhausen, im Rechenzentrumspark **Falkenstein (Vogtland), Deutschland**. Hetzner
betreibt die Server in unserem Auftrag.

**Zweck und Rechtsgrundlage:** Bereitstellung des Dienstes (Art. 6 Abs. 1 lit. b DSGVO).

**Speicherdauer:** bis Sie die Daten löschen. Gelöschte Gegenstände liegen im Papierkorb und werden dort nach
**30 Tagen** endgültig gelöscht, oder früher, wenn Sie den Papierkorb leeren. Wird ein Inventar gelöscht, wird
sein gesamter Inhalt gelöscht.

**Export und Import:** Sie können ein Inventar mit seinen Gegenständen und Fotos jederzeit als Datei
exportieren. Beim Import wird die hochgeladene Datei nur vorübergehend während der Verarbeitung gespeichert.

**Daten anderer Personen:** Tragen Sie Daten anderer Personen ein (z. B. von Familienmitgliedern, Beschäftigten
oder Kunden), stützen wir deren Speicherung auf Art. 6 Abs. 1 lit. f DSGVO (Ihr und unser berechtigtes Interesse
an der Nutzung des von Ihnen gewählten Dienstes). Eine Auftragsverarbeitungsvereinbarung für Unternehmen bieten wir
derzeit nicht an.

### 8. Suche nach Bedeutung, Duplikat-Hinweise und Platz-Vorschläge

Damit Sie Dinge auch ohne den genauen Wortlaut finden, wandelt taldro den Text jedes Gegenstands (Name,
Beschreibung, Tags, Eigenschaften) und Ihre Suchanfragen in Zahlenvektoren um („Embeddings"). Das geschieht **ausschließlich auf
unserem eigenen Server** mit einem frei verfügbaren Modell (multilingual-e5-small); der Text wird dafür an
niemanden übermittelt. Die Embeddings werden beim Gegenstand gespeichert und mit ihm gelöscht. Hinweise auf
mögliche Duplikate und Vorschläge, wo ein neuer Gegenstand hingehört, nutzen dieselben Embeddings und laufen
ebenfalls nur auf unserem Server.

**Rechtsgrundlage:** Art. 6 Abs. 1 lit. b DSGVO.

### 9. KI-Funktionen (Anthropic)

#### 9.1 Welche Funktionen Daten an einen KI-Anbieter senden

Die folgenden Funktionen nutzen ein externes KI-Modell (Claude) und senden dafür Daten an Anthropic. Die Anfragen
stellt unser Server, nicht Ihr Gerät; Anthropic erhält daher weder Ihre IP-Adresse noch Ihren Anzeigenamen, Ihre
E-Mail-Adresse oder eine Kennung Ihres Kontos. Was Sie selbst in Fotos, Fragen oder Gegenständen festhalten,
wird jedoch wie beschrieben übermittelt.

- **Entwurf aus einem Foto:** Das Foto eines neuen Gegenstands wird gesendet; Anthropic schlägt Name,
  Beschreibung, Eigenschaften und Tags vor. Gespeichert wird erst, wenn Sie speichern. In der Web-App und in den
  Apps ist diese Funktion **standardmäßig eingeschaltet**, wenn sie auf dem Server verfügbar ist: Wählen Sie für
  einen neuen Gegenstand ein Foto aus, wird es automatisch gesendet. Sie können das in den Einstellungen
  abschalten; die Einstellung gilt je Gerät bzw. Browser.
- **Suche per Foto:** Das Foto wird zusammen mit den Namen von bis zu 12 zuletzt geänderten Gegenständen des
  durchsuchten Inventars gesendet (damit die Beschreibung in der Sprache Ihres Inventars kommt). Mit der
  Beschreibung sucht taldro auf dem eigenen Server. Zur Bestätigung eines Treffers kann ein zweiter Aufruf das
  Foto mit den Namen von bis zu 5 Kandidaten senden. Das Foto wird von taldro nicht gespeichert.
- **„Frag taldro":** Ihre Frage (bis zu 2.000 Zeichen) wird zusammen mit bis zu 40 Gegenständen gesendet, die
  sie beantworten könnten (jeweils interne Kennung, Name, Ort, Menge, Anzahl enthaltener Dinge und Zeitpunkt der
  letzten Änderung), sowie mit den bisherigen Fragen und Antworten desselben Gesprächs (bis zu 20 Runden).
  Gesprochene Fragen werden in der Android-App auf dem Gerät selbst in Text umgewandelt; es verlässt dabei kein
  Ton das Gerät. Antworten liest die Sprachausgabe Ihres Geräts vor; taldro sendet dafür nichts an uns oder
  Anthropic. „Frag taldro" beantwortet Fragen; Änderungen an Ihrem Inventar nimmt es nicht vor.

Die Funktionen laufen nur, wenn Sie sie auslösen (beim Entwurf aus einem Foto: durch die Auswahl des Fotos,
solange die Automatik eingeschaltet ist). Bitte senden Sie keine Fotos oder Fragen mit Inhalten, die kein
Dritter sehen soll, etwa Dokumente mit personenbezogenen Daten anderer Menschen.

Bevor eine KI-Funktion zum ersten Mal etwas sendet, fragt taldro, ob es das darf, und sagt, was an wen geht.
Bis Sie es erlauben, wird nichts an Anthropic gesendet, auch nicht vom automatischen Entwurf. Sie können die
Erlaubnis jederzeit in den Einstellungen („Allow AI features") zurücknehmen. Diese Abfrage ist die Art, wie die
Apps Sie entscheiden lassen; an der Rechtsgrundlage in Abschnitt 9.4 ändert sie nichts.

#### 9.2 Empfänger

Anbieter ist **Anthropic Ireland, Limited**, Dublin, Irland, über die kommerzielle Programmierschnittstelle
(API), das in unserem Auftrag tätig ist. Die Verarbeitung findet auch bei der Muttergesellschaft **Anthropic, PBC** (San Francisco, USA) und deren
Unterauftragsverarbeitern statt, also in den **USA**.

Nach Anthropics Bedingungen für kommerzielle Kunden werden die Daten **nicht zum Training von KI-Modellen**
verwendet und von Anthropic **innerhalb von 30 Tagen** gelöscht. Inhalte, die Anthropics automatische Systeme als
Verstoß gegen die Nutzungsrichtlinien einstufen, kann Anthropic bis zu 2 Jahre aufbewahren und die dabei
ermittelten Bewertungen bis zu 7 Jahre; außerdem länger, soweit gesetzlich vorgeschrieben.

#### 9.3 Übermittlung in die USA

Wir stützen diese Übermittlung nicht auf den Angemessenheitsbeschluss zum EU-U.S. Data Privacy Framework.
Grundlage sind die **EU-Standardvertragsklauseln** (Durchführungsbeschluss (EU) 2021/914, Modul 2 bzw. 3;
Art. 46 Abs. 2 lit. c DSGVO), die nach Anthropics Bedingungen für kommerzielle Kunden Bestandteil von Anthropics
Data Processing Addendum sind. Eine Kopie erhalten Sie auf Anfrage an die Adresse in Abschnitt 1. Behörden in den USA können unter Umständen auf die übermittelten Daten zugreifen.

#### 9.4 Rechtsgrundlage

Art. 6 Abs. 1 lit. b DSGVO: Die KI-Funktionen sind Teil des Dienstes, und jede Übermittlung geschieht, weil Sie
die Funktion nutzen. Soweit Ihre Inhalte personenbezogene Daten Dritter enthalten, stützen wir die Verarbeitung
auf Art. 6 Abs. 1 lit. f DSGVO (Ihr und unser berechtigtes Interesse an der von Ihnen gewünschten Funktion).
Sie müssen die KI-Funktionen nicht nutzen und können den automatischen Entwurf jederzeit abschalten; alle übrigen
Funktionen von taldro bleiben verfügbar.

#### 9.5 Was taldro speichert

- **Gespräche mit „Frag taldro":** Ihre Fragen und die Antworten (nicht die an Anthropic gesendeten
  Gegenstandslisten), als Titel die ersten 60 Zeichen der ersten Frage, und Verweise auf die genannten
  Gegenstände, damit Folgefragen auf allen Geräten funktionieren. Sie werden **30 Tage nach der letzten Nutzung**
  des Gesprächs automatisch gelöscht; Sie können ein Gespräch oder alle jederzeit selbst löschen.
- **Fotos** für einen Entwurf oder die Suche speichert taldro nicht, solange Sie sie nicht selbst als Foto eines
  Gegenstands speichern.

#### 9.6 Nutzungsstatistik

Für jeden Aufruf des KI-Anbieters speichert taldro einen Nutzungseintrag: Ihr Konto, das Inventar, die Art der
Aktion, Anbieter und Modell, die Zahl der verarbeiteten Tokens, die Kosten, das Ergebnis (z. B. erfolgreich oder
Zeitüberschreitung), den Zeitpunkt und gegebenenfalls den Tarif, über den die Aktion abgerechnet wurde. **Nie**
das Foto, die Frage oder die Antwort. Damit zählen wir freie Kontingente und Tarifkontingente und
behalten die KI-Kosten im Blick.

**Rechtsgrundlage:** Art. 6 Abs. 1 lit. b DSGVO (Kontingente Ihres Kontos bzw. Tarifs) und Art. 6 Abs. 1 lit. f
DSGVO (unser berechtigtes Interesse an der Kontrolle der Kosten und der Verhinderung von Missbrauch).
**Speicherdauer:** solange Ihr Konto besteht, denn aus diesen Einträgen ergibt sich, wie viel Ihres
KI-Kontingents verbraucht ist (das kostenlose Probierkontingent gilt für die gesamte Lebensdauer des Kontos).
Löschen Sie Ihr Konto, wird der Verweis auf Ihr Konto entfernt; als Kostennachweis bleiben die Einträge mit der
früheren Kennung Ihres Kontos erhalten, die dann in unserer Datenbank keiner Person mehr zugeordnet ist. Eine
Zuordnung wäre nur noch über ältere Datensicherungen möglich, also höchstens bis zu deren Ablauf (etwa 13 Monate,
Abschnitt 14); danach sind die Einträge anonym. Wird ein Inventar gelöscht, wird auch der Verweis auf das
Inventar entfernt.

### 10. Etiketten drucken

Wenn Sie einen Etikettendrucker koppeln, läuft das Programm taldro-print auf einem Ihrer Rechner und holt
Druckaufträge von unserem Server. Wir speichern zum gekoppelten Programm einen Namen, einen Hash seines
Zugangsschlüssels, seine Version, die gemeldeten Drucker und Etikettenformate und den Zeitpunkt des letzten
Kontakts. Ein Druckauftrag enthält ein PDF mit dem Etikett (QR-Link, Nummer, Name des Gegenstands); das PDF wird
gelöscht, sobald das Etikett gedruckt, fehlgeschlagen oder abgebrochen ist. Der Eintrag über den Auftrag (Status,
Zeiten, Fehlergrund, wer ihn ausgelöst hat) wird **30 Tage** nach Abschluss gelöscht. Kopplungscodes werden nach
einem Tag gelöscht, widerrufene Druckprogramme 30 Tage nach dem Widerruf. Ein gekoppeltes Druckprogramm kann nur
seine eigenen Aufträge abrufen, nicht Ihr Inventar lesen.

Etiketten, die Sie ohne gekoppelten Drucker aus dem Browser drucken, speichert taldro nicht.

**Rechtsgrundlage:** Art. 6 Abs. 1 lit. b DSGVO.

### 11. Tarifschlüssel

Bezahlte Tarife können derzeit nicht gebucht werden; taldro verarbeitet keine Zahlungen und keine
Rechnungsdaten. Tarife werden als Tarifschlüssel vergeben, die man in taldro einlöst. Lösen Sie einen
Tarifschlüssel ein, den wir Ihnen ausgegeben haben, speichern wir den Schlüssel und was er gewährt (Tarif, Plätze,
Gegenstandsgrenze, KI-Kontingent, Laufzeit, Name des Lizenznehmers, Kundenkennung), mit Ihrem Konto und dem
Zeitpunkt der Einlösung. Sobald Tarife gebucht werden können, ergänzen wir diese Erklärung vorher.

**Rechtsgrundlage:** Art. 6 Abs. 1 lit. b DSGVO.
**Speicherdauer:** bis zur Löschung Ihres Kontos, auch wenn Sie den Schlüssel vorher freigeben.

### 12. Cookies und Speicher auf Ihrem Gerät

**Web-App:** Die Web-App setzt **ein einziges Cookie**, `__Host-taldro_session`. Es hält Sie angemeldet: Es
enthält Ihr Zugangstoken so verschlüsselt, dass weder die Seite selbst noch Dritte es lesen können, und wird nur
an ui.taldro.com gesendet. Es läuft nach **30 Tagen** ab, beim Schließen des Browsers, wenn Sie sich ohne die
Option „Stay signed in for 30 days" (angemeldet bleiben) anmelden, und wird beim Abmelden gelöscht. Läuft das
Cookie ab, ohne dass Sie sich abmelden, bleibt die zugehörige Anmeldung auf dem Server bestehen, bis sie wie in
Abschnitt 5 beschrieben endet.

Außerdem speichert die Web-App einige Einstellungen im lokalen Speicher Ihres Browsers: ob Entwürfe aus Fotos
automatisch starten, ob beim Speichern ein Etikett gedruckt wird, welches Inventar Sie zuletzt geöffnet haben,
welche Fotos eines unterbrochenen Imports noch zu senden sind und gegebenenfalls die gewählte Hell-/Dunkel-
Darstellung. Diese Angaben verlassen Ihren Browser nicht.

**Apps:** Die Apps speichern auf Ihrem Gerät Ihr Zugangstoken, die Adresse des Servers und Ihre Einstellungen,
damit Sie angemeldet bleiben und die App funktioniert.

Das Cookie und diese Speicherungen sind unbedingt erforderlich, um den von Ihnen gewünschten Dienst
bereitzustellen; eine Einwilligung ist dafür nicht nötig (§ 25 Abs. 2 Nr. 2 TDDDG). Die anschließende
Verarbeitung stützen wir auf Art. 6 Abs. 1 lit. b DSGVO. Es gibt **keine Tracking-, Statistik- oder
Werbe-Cookies**, und weder die Website noch die Web-App lädt Inhalte von fremden Servern.

### 13. Die Apps

Die Apps nutzen die **Kamera** nur, um Fotos aufzunehmen und Codes zu scannen, **NFC** nur, um Tags zu lesen und
zu beschreiben, und das **Mikrofon** nur, während Sie eine Frage sprechen. Die Spracherkennung läuft auf dem
Gerät; ist auf Ihrem Gerät keine Erkennung ohne Internet verfügbar, bietet die App das Mikrofon gar nicht an.
Antworten liest die Sprachausgabe Ihres Geräts vor; ob diese dafür Daten an ihren Anbieter sendet, hängt von
deren Einstellungen ab. Die Apps enthalten keine Werbung, kein Tracking und keine eigenen Absturzberichte; zum
Barcode-Scanner der Android-App siehe unten.

**Barcode-Scanner (Android):** Zum Erkennen von QR- und Barcodes nutzt die Android-App die Bibliothek **ML Kit**
der Google LLC bzw. Google Ireland Limited. Die Erkennung selbst geschieht auf dem Gerät; das Kamerabild wird
nicht an Google gesendet. ML Kit übermittelt jedoch technische Diagnose- und Nutzungsdaten an Google: Angaben zum
Gerät (Hersteller, Modell, Betriebssystem), zur App (Paketname, Version), Leistungswerte, Konfiguration,
Fehlercodes und eine zufällige Kennung je Installation. Rechtsgrundlage ist Art. 6 Abs. 1 lit. f DSGVO (unser
berechtigtes Interesse an einer zuverlässigen Code-Erkennung). Google kann diese Daten auch in den USA
verarbeiten; Google LLC ist nach eigenen Angaben unter dem EU-U.S. Data Privacy Framework zertifiziert, für das
ein Angemessenheitsbeschluss der EU-Kommission besteht (Art. 45 DSGVO). Weitere Informationen:
https://developers.google.com/ml-kit/android-data-disclosure und https://policies.google.com/privacy.

**App-Stores:** Wenn Sie eine App über Google Play oder den Apple App Store laden, verarbeiten Google bzw. Apple
dabei Daten (etwa zu Ihrem Konto und dem Download) in eigener Verantwortung. Es gelten deren
Datenschutzhinweise.

### 14. Datensicherung

Zum Schutz vor Datenverlust wird die gesamte Datenbank **stündlich** gesichert, verschlüsselt (restic), auf einen
Speicher (Storage Box) der Hetzner Online GmbH in Falkenstein (Vogtland), Deutschland. Wir behalten stündliche
Sicherungen für 24 Stunden, tägliche für 7 Tage, wöchentliche für 4 Wochen und monatliche für 12 Monate. Daten,
die Sie löschen, bleiben deshalb in älteren Sicherungen enthalten, bis diese automatisch ablaufen, **höchstens
etwa 13 Monate**. Sicherungen nutzen wir nur, um den Dienst nach einem Datenverlust wiederherzustellen. Wird
eine Sicherung eingespielt, sind Daten, die Sie nach dem Zeitpunkt dieser Sicherung gelöscht haben, zunächst
wieder vorhanden; Sie können sie dann erneut löschen oder uns um Löschung bitten.

**Rechtsgrundlage:** Art. 6 Abs. 1 lit. f DSGVO, unser und Ihr berechtigtes Interesse, keine Daten zu verlieren,
sowie Art. 32 DSGVO.

### 15. Sicherheit

Alle Verbindungen zu taldro sind per TLS verschlüsselt. Passwörter speichern wir nur als Argon2-Hash,
Zugangstoken, E-Mail-Links und Kopplungscodes nur als Hash. Die Datensicherungen sind verschlüsselt.

### 16. Empfänger

Wir verkaufen keine Daten und geben sie an niemanden weiter, außer an die folgenden Dienstleister, oder wenn wir
gesetzlich dazu verpflichtet sind:

| Empfänger | Zweck | Ort | Grundlage der Übermittlung in Drittländer |
|---|---|---|---|
| Hetzner Online GmbH, Gunzenhausen | Server, Datenbank, Protokolle, Datensicherungen | Deutschland | keine Übermittlung in Drittländer |
| Proton AG, Plan-les-Ouates | E-Mail-Versand und -Empfang | Schweiz | Angemessenheitsbeschluss (Art. 45) |
| Anthropic Ireland, Limited, Dublin, mit Anthropic, PBC | KI-Funktionen, nur bei Nutzung | Irland, USA | Standardvertragsklauseln (Art. 46 Abs. 2 lit. c), siehe Abschnitt 9.3 |
| Google (ML Kit), nur Android-App | Diagnose des Barcode-Scanners | EU / USA | Art. 6 Abs. 1 lit. f; Data Privacy Framework (Art. 45), siehe Abschnitt 13 |

Die anderen Mitglieder eines Inventars sehen dessen Inhalte und die Mitgliederliste (Abschnitte 5 und 7).

### 17. Speicherdauer im Überblick

| Daten | Speicherdauer |
|---|---|
| Zugriffs- und Fehlerprotokolle | 31 Tage |
| Konto, Mitgliedschaften, eingelöste Tarifschlüssel | bis zur Löschung des Kontos |
| Zähler zur Begrenzung von Anfragen | nur im Arbeitsspeicher, spätestens bis zum Neustart des Servers |
| Anmeldungen | bis zur Abmeldung, zum Beenden der Anmeldung oder zur Löschung des Kontos (derzeit kein Ablaufdatum) |
| Selbst erstellte API-Tokens | bis zum gewählten Ablaufdatum, Widerruf oder zur Löschung des Kontos |
| E-Mail-Links | bis 7 Tage nach Ablauf |
| Inventarinhalte und Fotos | bis zur Löschung durch Sie |
| Papierkorb | 30 Tage |
| Gespräche mit „Frag taldro" | 30 Tage nach letzter Nutzung |
| KI-Nutzungseinträge | solange das Konto besteht; danach ohne Verweis auf das Konto (siehe 9.6) |
| Druckaufträge | 30 Tage nach Abschluss (PDF sofort) |
| Datensicherungen | höchstens etwa 13 Monate |
| E-Mail-Korrespondenz | bis zur Erledigung; aufbewahrungspflichtige Nachrichten bis Fristende |

### 18. Ihre Rechte

Sie haben das Recht auf Auskunft (Art. 15 DSGVO), Berichtigung (Art. 16), Löschung (Art. 17), Einschränkung der
Verarbeitung (Art. 18) und Datenübertragbarkeit (Art. 20). Eine Verarbeitung auf Grundlage einer Einwilligung
findet nicht statt; es gibt daher auch keine Einwilligung zu widerrufen. Viele dieser Rechte können Sie direkt in taldro
ausüben: Sie können Ihre Daten jederzeit ändern, löschen und Inventare mit Gegenständen und Fotos als Datei
exportieren. Im Übrigen genügt eine Nachricht an die Adresse in Abschnitt 1.

**Widerspruchsrecht (Art. 21 DSGVO):** Soweit wir Daten auf Grundlage von Art. 6 Abs. 1 lit. f DSGVO
verarbeiten, können Sie aus Gründen, die sich aus Ihrer besonderen Situation ergeben, jederzeit widersprechen.
Wir verarbeiten die Daten dann nicht mehr, es sei denn, wir können zwingende schutzwürdige Gründe nachweisen, die
Ihre Interessen überwiegen, oder die Verarbeitung dient der Geltendmachung, Ausübung oder Verteidigung von
Rechtsansprüchen.

**Beschwerderecht (Art. 77 DSGVO):** Sie können sich bei einer Datenschutz-Aufsichtsbehörde beschweren, etwa bei
der für uns zuständigen: Bayerisches Landesamt für Datenschutzaufsicht (BayLDA), Promenade 18, 91522 Ansbach,
https://www.lda.bayern.de.

### 19. Pflicht zur Bereitstellung, keine automatisierten Entscheidungen

Ohne E-Mail-Adresse, Anzeigenamen und Passwort können wir kein Konto anlegen; ohne die IP-Adresse kann keine
Verbindung zu unseren Servern hergestellt werden. Alle weiteren Angaben sind freiwillig. Eine automatisierte Entscheidungsfindung einschließlich Profiling im Sinne von Art. 22 DSGVO findet
nicht statt. Vorschläge der KI-Funktionen werden erst wirksam, wenn Sie sie übernehmen.

### 20. Änderungen

Wir passen diese Erklärung an, wenn sich taldro oder die Rechtslage ändert. Es gilt die jeweils auf taldro.com
veröffentlichte Fassung.

---

## English

*Translation for information only. The German version above is binding.*

### 1. Controller

The controller for the processing of personal data in taldro (Art. 4(7) GDPR) is:

Florian Schauer
Sudetenring 50
94234 Viechtach
Germany

Email: taldro@schauer.to

We have not appointed a data protection officer because the law does not require one (Art. 37 GDPR, § 38 BDSG).
Please send questions about your data and requests to exercise your rights to the email or postal address above.

### 2. Scope

This notice covers

- the website **taldro.com**,
- the web app at **ui.taldro.com**,
- the server at **api.taldro.com**, which the web app, the taldro apps for Android and iOS and the taldro-print
  program talk to, and
- the **taldro apps** while they are connected to our server (api.taldro.com).

taldro can also be run on other servers. If you use the app or the web app with a server someone else runs, that
operator is responsible for the data processed there; this notice does not apply to it, and the app sends
nothing to us in that case.

### 3. The website taldro.com

The website sets no cookies, runs no JavaScript and loads nothing from other servers (its font is served from our
own server). There is no analytics, no tracking and no advertising.

To deliver a page, our server necessarily processes your IP address. Every request is also recorded in the access
log (see section 4).

### 4. Access and error logs (all services)

For every request to taldro.com and its subdomains (including ui.taldro.com, api.taldro.com and our test
environments) our reverse proxy stores a log entry with: your **IP address** and source port, date and time, the
host requested, the request method, the path requested including any URL parameters (so, for links from our emails
and invitation links, the code they contain), the protocol, the TLS version and cipher, the response status, the
amount of data transferred, the processing time and the internal service that answered. Your browser's identifier
(user agent), the page you came from (referrer) and other request headers are not logged. Our servers
also write technical error and operations logs; these may contain internal identifiers (e.g. of accounts,
inventories or items) and, when something fails, short excerpts of the content being processed.

For some functions (such as registering, sending emails to confirm an address or reset a password, redeeming plan
keys, pairing a printer or the AI features) we limit the number of requests per IP address or network or per
account. The counters for this (the IP address or network, or the account's identifier, with the times of the
latest attempts) are held only in memory and never stored
permanently; an attempt counts for at most one hour, and all counters are discarded at the latest when the
server next restarts.

**Purpose:** operating the service, keeping it stable and secure, finding faults, preventing and investigating
attacks and abuse.
**Legal basis:** Art. 6(1)(f) GDPR; our legitimate interest is a working and secure service.
**Retention:** logs are deleted automatically after **31 days**.

### 5. Your account

Registration requires an invitation. To create an account you provide your **email address**, a **display name**
and a **password**. We store the email address, the display name, a one-way hash of the password (Argon2; we do
not store the password itself), when the account was created and last changed, whether and when you confirmed
your email address, a counter of password resets and when you last ran an import.

When you sign in we create an access token and store only its hash, a name (e.g. for the device), its type, and
when it was created and last used. A sign-in currently has no expiry on the server: it lasts until you sign out,
end it under "Devices and tokens" in the account settings, change your password (which ends your other sign-ins)
or reset it (which ends all of them), or delete your account. API tokens you create yourself are stored the same
way, with an expiry if you choose one.

An invitation records which inventory it is for, the role it grants, who created it, how often it may be and has
been used, and when it expires. Memberships record who is a member of an inventory, with which role (owner,
editor, viewer) and since when. All other members of an inventory, whatever their role, see your display name, your
**email address**, your role and your joining date in its member list.

**Purpose and legal basis:** providing the account and the service (Art. 6(1)(b) GDPR).
**Retention:** until you delete your account; sign-ins until they end as described above. API tokens with an
expiry are deleted within an hour of expiring.

**Deleting your account:** you can delete your account at any time in the account settings. This immediately
deletes your account, your sign-ins and API tokens, your memberships, the invitations you created, your pending
email links, the plan keys you redeemed and your "Ask taldro" conversations. If you are the only owner of an
inventory, you must first hand it to another owner or delete it. Content you added to shared inventories belongs
to the inventory and stays there. Where records merely point to your account (e.g. "created by" on paired print
programs or print jobs), that link is removed. For AI usage records see section 9.6, for backups section
14.

### 6. Email

**Account emails.** We send email only when your account needs it: to confirm your email address, to reset your
password and to confirm a new email address. No newsletters, no advertising. Each link in such an email works once
and expires; we store only a hash of the link, the kind of email, for an address change the new address, and when
the link was created, expires and was used. These records are deleted no later than 7 days after they expire.
Legal basis: Art. 6(1)(b) GDPR.

**Contacting us by email.** If you write to taldro@schauer.to (for example with a question or to ask for an
invitation), we process your address, your name if given, and the content of your message to answer you; an
invitation is sent to you by email. Legal basis: Art. 6(1)(b) GDPR where your request concerns your account or
aims at using taldro, otherwise Art. 6(1)(f) GDPR (our legitimate interest in answering enquiries). We delete the
correspondence once it is settled. Only where a message must be kept under tax or commercial law (§ 147 AO,
§ 257 HGB) do we keep it until the statutory period ends (Art. 6(1)(c) GDPR).

**Service provider.** Email is sent and received through **Proton AG**, Route de la Galaise 32, 1228
Plan-les-Ouates, Switzerland, which acts on our behalf. Proton receives the recipient or sender address and
the content of the email. Switzerland is covered by an adequacy decision of the European Commission (Art. 45
GDPR).

### 7. Your inventories and photos

What you enter in taldro is stored on our server: inventories, items, boxes, shelves and rooms with their names,
descriptions, properties, quantities, numbers, tags and codes (NFC, QR, barcodes), photos (with a thumbnail) and
the trash.

The web app and the apps shrink a photo before uploading it and save it anew as a JPEG; the camera's metadata
(e.g. GPS location, device, serial number) is not carried over. Photos that reach us another way (for example
through the programming interface with an API token, or in an import file) are stored as they arrive, including
any metadata they contain.

Please note: your entries and photos may contain personal data, including about other people (e.g. people in a
photo). Only store what you are allowed to store.

The members of an inventory see its content according to their role; other taldro users do not. As the
operator we have technical access to the stored data; we use it only to run the service.

**Where:** in a PostgreSQL database (photos included) on servers of **Hetzner Online GmbH**, Industriestr. 25,
91710 Gunzenhausen, Germany, in its data centre park in **Falkenstein (Vogtland), Germany**. Hetzner runs the
servers on our behalf.

**Purpose and legal basis:** providing the service (Art. 6(1)(b) GDPR).

**Retention:** until you delete it. Deleted items go to the trash and are deleted for good after **30 days**, or
earlier if you empty the trash. Deleting an inventory deletes all of its content.

**Export and import:** you can export an inventory with its items and photos as a file at any time. During an import, the uploaded file is stored only temporarily while it is processed.

**Other people's data:** if you enter data about other people (e.g. family members, employees or customers), we
base storing it on Art. 6(1)(f) GDPR (your and our legitimate interest in using the service you chose). We do not
currently offer a data processing agreement for businesses.

### 8. Search by meaning, duplicate hints and placement suggestions

So that you can find things without the exact words, taldro turns the text of each item (name, description,
tags, properties) and your search queries into vectors of numbers ("embeddings"). This happens **only on our own server** with an openly
available model (multilingual-e5-small); the text is not sent to anyone for this. Embeddings are stored with the
item and deleted with it. Hints about possible duplicates and suggestions of where a new item belongs use the same
embeddings and also run only on our server.

**Legal basis:** Art. 6(1)(b) GDPR.

### 9. AI features (Anthropic)

#### 9.1 Which features send data to an AI provider

The following features use an external AI model (Claude) and send data to Anthropic for this. The requests are
made by our server, not by your device, so Anthropic receives neither your IP address nor your display name, your
email address or an identifier of your account. Whatever you yourself record in photos, questions or items is,
however, sent as described.

- **Draft from a photo:** the photo of a new item is sent; Anthropic suggests a name, description, properties and
  tags. Nothing is saved until you save. In the web app and the apps this feature is **switched on by default**
  when the server offers it: when you choose a photo for a new item, it is sent automatically. You can switch this
  off in the settings; the setting applies per device or browser.
- **Find by photo:** the photo is sent together with the names of up to 12 recently changed items of the
  inventory you search (so that the description comes in your inventory's language). taldro then searches with
  that description on its own server. To confirm a match, a second call may send the photo with the names of up
  to 5 candidates. taldro does not store the photo.
- **Ask taldro:** your question (up to 2,000 characters) is sent together with up to 40 items that may answer it
  (for each: internal identifier, name, location, quantity, number of things inside and when it was last
  changed), and the earlier questions and answers of the same conversation (up to 20 turns). In the Android app,
  spoken questions are turned into text on the device itself; no audio leaves the device. Answers are read
  aloud by your device's text-to-speech engine; taldro sends nothing to us or Anthropic for this. Ask taldro
  answers questions; it does not change your inventory.

The features run only when you trigger them (for drafts from a photo: by choosing the photo while the automatic
draft is switched on). Please do not send photos or questions containing anything no third party should
see, such as documents with personal data of other people.

Before any AI feature sends anything for the first time, taldro asks whether it may, and says what is sent and to
whom. Until you allow it, nothing is sent to Anthropic, also not by the automatic draft. You can take the
permission back in the settings ("Allow AI features") at any time. This question is how the apps let you decide;
it does not change the legal basis in section 9.4.

#### 9.2 Recipient

The provider is **Anthropic Ireland, Limited**, Dublin, Ireland, through its commercial programming interface
(API), which acts on our behalf. Processing also takes place at
its parent company **Anthropic, PBC** (San Francisco, USA) and its sub-processors, i.e. in the **USA**.

Under Anthropic's terms for commercial customers the data is **not used to train AI models** and is deleted by
Anthropic **within 30 days**. Content that Anthropic's automated systems flag as violating its usage policy may be
kept for up to 2 years and the resulting classification scores for up to 7 years; data may be kept longer where
the law requires.

#### 9.3 Transfer to the USA

We do not rely on the adequacy decision for the EU-U.S. Data Privacy Framework for this transfer. Its basis is the
**EU standard contractual clauses** (Commission Implementing Decision (EU) 2021/914, Module 2 or 3; Art. 46(2)(c)
GDPR), which under Anthropic's terms for commercial customers are part of Anthropic's Data Processing Addendum. You can obtain a copy by writing to the address in section 1.
Authorities in the USA may in some circumstances access the transferred data.

#### 9.4 Legal basis

Art. 6(1)(b) GDPR: the AI features are part of the service, and each transfer happens because you use the
feature. Where your content contains personal data of third parties, we rely on Art. 6(1)(f) GDPR (your and our
legitimate interest in the feature you asked for). You do not have to use the AI features and can switch off the
automatic draft at any time; everything else in taldro keeps working.

#### 9.5 What taldro stores

- **Ask taldro conversations:** your questions and the answers (not the item lists sent to Anthropic), the first
  60 characters of the first question as the title, and references to the items mentioned, so that follow-up
  questions work on all your devices. They are deleted automatically **30 days after the conversation was last
  used**; you can delete one or all of them at any time.
- **Photos** sent for a draft or a search are not stored by taldro unless you save them yourself as an item's
  photo.

#### 9.6 Usage records

For every call to the AI provider taldro stores a usage record: your account, the inventory, the kind of action,
provider and model, the number of tokens processed, the cost, the outcome (e.g. success or timeout), the time and,
where applicable, the plan the action was counted against. **Never** the photo, the question or the answer. We use these records to count free and plan allowances and to keep track of AI costs.

**Legal basis:** Art. 6(1)(b) GDPR (the allowances of your account or plan) and Art. 6(1)(f) GDPR (our legitimate
interest in controlling costs and preventing abuse).
**Retention:** as long as your account exists, because these records determine how much of your AI allowance has
been used (the free taste allowance applies for the whole life of the account). If you delete your account, the
link to your account is removed; as a cost record the entries are kept with your account's former identifier,
which our database then no longer links to any person. It could only be linked again through older backups, so at
most until they expire (about 13 months, section 14); after that the records are anonymous. If an inventory is
deleted, the link to the inventory is removed as well.

### 10. Printing labels

If you pair a label printer, the taldro-print program runs on a computer of yours and fetches print jobs from our
server. For the paired program we store a name, a hash of its access key, its version, the printers and label
formats it reports and when it was last in contact. A print job contains a PDF with the label (QR link, number,
item name); the PDF is deleted as soon as the label is printed, fails or is cancelled. The record of the job
(state, times, reason for a failure, who started it) is deleted **30 days** after it finished. Pairing codes are
deleted after one day, revoked print programs 30 days after revocation. A paired print program can fetch only its
own jobs; it cannot read your inventory.

Labels you print from the browser without a paired printer are not stored by taldro.

**Legal basis:** Art. 6(1)(b) GDPR.

### 11. Plan keys

Paid plans cannot be booked yet; taldro processes no payments and no invoicing data. Plans are issued as plan keys
that are redeemed in taldro. When you redeem a plan key we issued to you, we store the key and what it grants
(plan, seats, item limit, AI allowance, period, licensee name, customer identifier) with your account and the time
of redemption. Before plans can be booked, we will extend this notice.

**Legal basis:** Art. 6(1)(b) GDPR.
**Retention:** until you delete your account, even if you release the key earlier.

### 12. Cookies and storage on your device

**Web app:** the web app sets **one cookie**, `__Host-taldro_session`. It keeps you signed in: it holds your access
token, encrypted so that neither the page itself nor anyone else can read it, and it is sent only to
ui.taldro.com. It expires after **30 days**, when you close the browser if you signed in without "Stay signed in for
30 days", and is deleted when you sign out. If the cookie expires without you signing out, the sign-in it belongs
to stays on the server until it ends as described in section 5.

The web app also keeps a few settings in your browser's local storage: whether drafts from photos start
automatically, whether a label prints when you save an item, the inventory you last opened, which photos of an
interrupted import are still to be sent and, if chosen, light or dark mode. These never leave your browser.

**Apps:** the apps store your access token, the server address and your settings on your device, so that you stay signed in and the app works.

The cookie and this storage are strictly necessary to provide the service you asked for, so no consent is needed
(§ 25(2) no. 2 TDDDG). The subsequent processing is based on Art. 6(1)(b) GDPR. There are **no tracking, analytics
or advertising cookies**, and neither the website nor the web app loads anything from other servers.

### 13. The apps

The apps use the **camera** only to take photos and scan codes, **NFC** only to read and write tags, and the
**microphone** only while you speak a question. Speech recognition runs on the device; if your device offers no
offline recognition, the app does not offer the microphone at all. Answers are read aloud by your device's
text-to-speech engine; whether it sends data to its provider depends on its settings. The apps contain no
advertising, no tracking and no crash reporting of their own; for the Android app's barcode scanner see below.

**Barcode scanner (Android):** to recognise QR codes and barcodes, the Android app uses the **ML Kit** library of
Google LLC / Google Ireland Limited. Recognition itself happens on the device; the camera image is not sent to
Google. ML Kit does, however, send technical diagnostic and usage data to Google: device information
(manufacturer, model, operating system), app information (package name, version), performance metrics,
configuration, error codes and a random per-installation identifier. The legal basis is Art. 6(1)(f) GDPR (our
legitimate interest in reliable code recognition). Google may also process this data in the USA; Google LLC states
that it is certified under the EU-U.S. Data Privacy Framework, which is covered by an adequacy decision of the
European Commission (Art. 45 GDPR). More information:
https://developers.google.com/ml-kit/android-data-disclosure and https://policies.google.com/privacy.

**App stores:** if you download an app through Google Play or the Apple App Store, Google or Apple process data
(e.g. about your account and the download) as independent controllers. Their privacy notices apply.

### 14. Backups

To protect against data loss, the whole database is backed up **every hour**, encrypted (restic), to a storage
service (Storage Box) of Hetzner Online GmbH in Falkenstein (Vogtland), Germany. We keep hourly backups for 24 hours, daily
ones for 7 days, weekly ones for 4 weeks and monthly ones for 12 months. Data you delete therefore remains in older
backups until they expire automatically, **at most about 13 months**. Backups are used only to restore the service
after a data loss. If a backup is restored, data you deleted after that backup was made is present again at first; you can then
delete it again or ask us to delete it.

**Legal basis:** Art. 6(1)(f) GDPR, our and your legitimate interest in not losing data, and Art. 32 GDPR.

### 15. Security

All connections to taldro are encrypted with TLS. Passwords are stored only as Argon2 hashes; access tokens, email
links and pairing codes only as hashes. Backups are encrypted.

### 16. Recipients

We do not sell data and do not pass it on to anyone except the following service providers, or where the law
obliges us to:

| Recipient | Purpose | Location | Basis for transfers to third countries |
|---|---|---|---|
| Hetzner Online GmbH, Gunzenhausen | servers, database, logs, backups | Germany | no transfer to third countries |
| Proton AG, Plan-les-Ouates | sending and receiving email | Switzerland | adequacy decision (Art. 45) |
| Anthropic Ireland, Limited, Dublin, with Anthropic, PBC | AI features, only when used | Ireland, USA | standard contractual clauses (Art. 46(2)(c)), see section 9.3 |
| Google (ML Kit), Android app only | barcode scanner diagnostics | EU / USA | Art. 6(1)(f); Data Privacy Framework (Art. 45), see section 13 |

The other members of an inventory see its content and its member list (sections 5 and 7).

### 17. Retention at a glance

| Data | Retention |
|---|---|
| Access and error logs | 31 days |
| Account, memberships, redeemed plan keys | until the account is deleted |
| Rate-limit counters | in memory only, at the latest until the server restarts |
| Sign-ins | until sign-out, ending the sign-in or account deletion (currently no expiry) |
| API tokens you create | until the expiry you chose, revocation or account deletion |
| Email links | until 7 days after expiry |
| Inventory content and photos | until you delete them |
| Trash | 30 days |
| Ask taldro conversations | 30 days after last use |
| AI usage records | while the account exists; afterwards without a link to the account (see 9.6) |
| Print jobs | 30 days after finishing (PDF immediately) |
| Backups | at most about 13 months |
| Email correspondence | until settled; messages that must be kept, until the statutory period ends |

### 18. Your rights

You have the right of access (Art. 15 GDPR), rectification (Art. 16), erasure (Art. 17), restriction of
processing (Art. 18) and data portability (Art. 20). No processing is based on consent, so there is no consent
to withdraw. You can exercise many of these directly in taldro: you can
change and delete your data at any time and export inventories with their items and photos as a file. Otherwise,
a message to the address in section 1 is enough.

**Right to object (Art. 21 GDPR):** where we process data on the basis of Art. 6(1)(f) GDPR, you may object at any
time on grounds relating to your particular situation. We will then stop processing the data unless we can
demonstrate compelling legitimate grounds that override your interests, or the processing serves the
establishment, exercise or defence of legal claims.

**Right to lodge a complaint (Art. 77 GDPR):** you may complain to a data protection supervisory authority, for
example the one responsible for us: Bayerisches Landesamt für Datenschutzaufsicht (BayLDA), Promenade 18, 91522
Ansbach, Germany, https://www.lda.bayern.de.

### 19. Obligation to provide data; no automated decisions

Without an email address, a display name and a password we cannot create an account; without your IP address
no connection to our servers can be made. Everything else is voluntary. There is no automated decision-making, including profiling, within the meaning of Art. 22 GDPR.
Suggestions from the AI features take effect only when you accept them.

### 20. Changes

We update this notice when taldro or the law changes. The version published on taldro.com applies.
