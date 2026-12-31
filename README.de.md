# gluonify-source

[English](README.md) · [Français](README.fr.md) · [Español](README.es.md) · [Italiano](README.it.md) · **Deutsch**

> **Gradle-Variante.** Derselbe Dienst, gebaut mit **Gradle** (Kotlin DSL) anstelle von Maven, existiert in [`gluonify-source-gradle`](https://github.com/gluonify/gluonify-source-gradle): derselbe Code, dieselben Tests, dieselben Plattformregeln.

**Der Ausgangspunkt für einen Quarkus-4-Dienst auf [Gluonify](https://gluonify.cloud).** Ein kleiner, vollständiger Dienst (»Notizen«), der mit lauffähigem Code und Tests zeigt, wie man:

1. einen **REST-Dienst** baut (Validierung, Rollen, OpenAPI);
2. eine **Weboberfläche** mit [Quinoa](https://quarkus.io/extensions/io.quarkiverse.quinoa/quarkus-quinoa/) baut (Vue 3, ausgeliefert von derselben ausführbaren Datei);
3. sich **an die Dienste von Gluonify anbindet**: Konfiguration und Geheimnisse (Top), Identitäts-Tokens (Charm), Daten (Gdown) oder verteilte Dateien, andere Anwendungen, von Photon empfangene Webhooks, PDF-Dokumente (Crystallon), statische Sites (Field), Domains und Richtlinien (Higgs);
4. ihn als **native ausführbare Datei baut** und **deployt**.

Er richtet sich an Entwickler oder an **einen KI-Assistenten**, die einen Dienst von Grund auf neu beginnen: Jede Entscheidung wird hier erklärt, jede Konfigurationszeile ist im Code kommentiert, und [`CLAUDE.md`](CLAUDE.md) fasst die Regeln für eine KI zusammen.

> Gluonify führt **native Quarkus-Anwendungen** (eine ausführbare Datei, ohne JVM) auf Debian-Maschinen aus. Sie geben Zugriff auf Ihren Code in Git; die Plattform baut, deployt, sichert und betreibt ihn.

## Inhaltsverzeichnis
1. [In 5 Minuten starten](#1-in-5-minuten-starten)
2. [Die Projektübersicht](#2-die-projektübersicht)
3. [Das Projekt umbenennen](#3-das-projekt-umbenennen)
4. [Einen REST-Dienst bauen](#4-einen-rest-dienst-bauen)
5. [Eine Oberfläche mit Quinoa bauen](#5-eine-oberfläche-mit-quinoa-bauen)
6. [Authentifizierung: die Tokens von Charm](#6-authentifizierung-die-tokens-von-charm)
7. [Anbindung an die Gluonify-Dienste](#7-anbindung-an-die-gluonify-dienste)
8. [Bauen](#8-bauen)
9. [Deployen](#9-deployen)
10. [Testen](#10-testen)
11. [Bekannte Stolperfallen](#11-bekannte-stolperfallen)
12. [Fehlerbehebung](#12-fehlerbehebung)

---

## 1. In 5 Minuten starten

**Voraussetzungen**: Java 25 (`JAVA_HOME`), Maven 3.9+. Node.js ist nicht nötig: Quinoa lädt seine eigene Version (v24.3.0) beim ersten Build herunter. Docker wird nur für die native ausführbare Datei gebraucht.

```bash
git clone https://github.com/gluonify/gluonify-source.git
cd gluonify-source
mvn quarkus:dev
```

Öffnen Sie <http://localhost:8080>: die Oberfläche (Notizen hinzufügen, auflisten, löschen). Außerdem:

| Adresse | Inhalt |
|---|---|
| `/` | die Vue-Oberfläche |
| `/api/notes` | die REST-API (JSON); die Liste ist ein 500, wenn der Speicher nicht antwortet oder eine Notiz nicht lesbar ist, und sie kann direkt nach einem Löschen auf einem anderen Knoten bis zu vier Sekunden dauern |
| `GET /api/notes/{id}` | eine Notiz (Rolle `source:read`); 404, wenn unbekannt, 500, wenn der Speicher nicht antwortet; dieselbe Verzögerung von bis zu vier Sekunden direkt nach einem Löschen auf einem anderen Knoten |
| `DELETE /api/notes/{id}` | löscht eine Notiz (Rolle `source:write`); 204 oder 404, wenn unbekannt |
| `GET /api/platform/ping/{app}` | fragt `/q/health/ready` einer anderen, in `uses` deklarierten Anwendung ab (Rolle `source:read`); antwortet mit dem Anwendungsnamen und ihrem HTTP-Status, 400 bei ungültigem Namen, 404 wenn die Anwendung nicht deklariert ist, 502 wenn nicht erreichbar oder wenn die ganze Antwort nicht innerhalb von 5 Sekunden eintrifft (die Meldung nennt nur die Art des Fehlers) oder 64 KiB überschreitet |
| `/api/documents/invoice` | `POST`: eine Rechnung als PDF, von Crystallon erzeugt, wenn es konfiguriert ist (siehe [§7](#dokumente-crystallon)) |
| `/q/swagger-ui` | die Dokumentation der API (interaktiv in Dev und Test, in Produktion nur lesbar: weder Authorize noch Try it out) |
| `/q/openapi` | der OpenAPI-Vertrag (JSON oder YAML) |
| `/q/health/ready` · `/q/health/live` | Gesundheit: »bereit« und »lebendig« (siehe [§7](#7-anbindung-an-die-gluonify-dienste)) |
| `/q/metrics` | Prometheus-Metriken |

In der **Entwicklung** wird kein Token verlangt: Eine Identität »dev« (mit allen Rollen) existiert nur in diesem Profil (`@IfBuildProfile("dev")`, in der ausführbaren Produktionsdatei nicht vorhanden). Die Notizen liegen **im Speicher** (`source.store=auto` fällt ohne dedizierte Datenbank auf den Speicher zurück): Sie verschwinden beim Beenden.

```bash
curl -s localhost:8080/api/notes -H 'Content-Type: application/json' -d '{"title":"Shopping","body":"some bread"}'
curl -s localhost:8080/api/notes
```

## 2. Die Projektübersicht

```
pom.xml                         EIGENSTÄNDIGES Maven-Projekt (Quarkus 4.0.1, Java 25): kein Gluonify-Parent
gluonify.json                   vom Builder von Gluonify (Bup) gelesen: nur die Dienste, die das SDK nicht erkennt (`uses`: charm, gdown); den Rest leitet Bup ab
crystallon/templates/           die Crystallon-Vorlage des Beispiels, wie die Konsole sie exportiert; der Builder installiert sie bei der Bereitstellung
Dockerfile.build                baut die native ausführbare Datei in Docker
src/main/resources/
  application.properties        die GESAMTE Konfiguration, Zeile für Zeile kommentiert
src/main/java/io/gluonify/source/
  SourceConfig.java             die Konfiguration der Anwendung (Präfix »source.«)
  AnswerDeadline.java           eine Frist für die ganze Antwort eines anderen Dienstes, Body inbegriffen
  notes/
    Note.java, NewNote.java     das Modell (Records) und der (validierte) Body zum Anlegen
    NotesResource.java          ← DAS MODELL EINER REST-RESSOURCE (zum Kopieren)
    NoteStore.java              das Speicher-Interface; drei Implementierungen:
    MemoryNoteStore.java          im Speicher (Entwicklung)
    FileNoteStore.java            Dateien in /distributed/std (dauerhaft, von den Replikaten geteilt)
    GraphNoteStore.java           Gdown, die Graphdatenbank der Plattform
    NoteStores.java             wählt die Implementierung (source.store): hier schließen Sie Ihre eigene an
    StoreHealth.java            die Bedingung »bereit« (/q/health/ready)
  platform/
    PlatformResource.java       von der Plattform bereitgestellte Variablen; Aufruf einer anderen Anwendung
    WebhookResource.java        Zustellungen von Photon empfangen
    SampleEventProcessing.java  was die Anwendung mit einem Ereignis macht: Ihres kommt hierhin
  documents/                    PDF-Dokumente mit Crystallon (optional)
    DocumentsResource.java      POST /api/documents/invoice: Ihre Rechnung hinein, ein PDF heraus
    InvoiceRequest.java         die Rechnung IHRER Domäne (validierter Body)
    InvoiceMapping.java         Ihre Rechnung -> die Daten der Vorlage (die einzige Klasse, die ihre Form kennt)
    Documents.java              ist Crystallon verfügbar? Nichts zu konfigurieren: Der Client kommt aus dem SDK (gluonify-plasma-quarkus)
    DocumentErrors.java         Fehler von Crystallon -> 403 / 422 / 502 / 504
    DocumentsReflection.java    Native Image: die Records der generierten Daten
    generated/                  vom Tab „Code“ von Crystallon generierter Code (nicht von Hand ändern)
  security/DevAuthentication.java   Entwicklungsidentität (nur Profil dev)
  security/AuthConfigResource.java GET /api/auth-config: was die Oberfläche für die Anmeldung bei Charm braucht (öffentlich)
src/main/webui/                 die Vue-3-Oberfläche (Vite + vitest), von Quinoa gebaut
  src/auth.js                   Anmeldung bei Charm (Autorisierungscode + PKCE) über das Kit @gluonify/ui
  vendor/gluonify-ui/           eingebettete Kopie des Kits (gluonify-ui/scripts/sync-vendor.sh, nie von Hand bearbeitet)
src/test/java/…                 229 Java-Tests; src/main/webui/src/*.test.js: 53 Oberflächentests
deploy/                         Beispiele: AppSpec, Domain, Photon-Webhook, Gdown-Datenbank
scripts/rename.py               benennt das Projekt um
```

## 3. Das Projekt umbenennen

Ihr Dienst heißt nicht `gluonify-source`. Ein Befehl ändert die Maven-Koordinaten, das Java-Paket (samt Ordnern), den Namen der ausführbaren Datei, den OpenAPI-Titel und die erwartete **Audience** der Tokens:

```bash
python3 scripts/rename.py com.acme shop-api com.acme.shop
mvn test
```

(`groupId` `com.acme`, `artifactId` `shop-api`, Java-Paket `com.acme.shop`. Das Skript kann gefahrlos erneut ausgeführt werden.) Der Name des Artefakts wird auch zum Namen der Anwendung auf Gluonify; wählen Sie ihn wie einen DNS-Namen: Kleinbuchstaben, Ziffern, Bindestriche.

## 4. Einen REST-Dienst bauen

Lesen Sie [`NotesResource.java`](src/main/java/io/gluonify/source/notes/NotesResource.java): Das ist das Modell. Um **Ihre** Ressource hinzuzufügen, zum Beispiel Bestellungen:

1. **Das Modell**: ein Java-`record` (unveränderlich, Jackson liest und schreibt es, OpenAPI beschreibt es).
   ```java
   public record Order(String id, String customer, int quantity) {}
   public record NewOrder(@NotBlank String customer, @Min(1) int quantity) {}   // validiert
   ```
2. **Die Ressource**: eine Klasse mit `@Path`, Methoden `@GET`/`@POST` …, Rollen mit `@RolesAllowed`, Validierung mit `@Valid`.
   ```java
   @Path("/api/orders")
   @Produces(MediaType.APPLICATION_JSON) @Consumes(MediaType.APPLICATION_JSON)
   public class OrdersResource {
       @POST @RolesAllowed("shop:write")
       public Response create(@Valid NewOrder in) { … return Response.created(uri).entity(order).build(); }
   }
   ```
3. **Die Dokumentation**: `@Operation(summary = "…")` und `@Tag(name = "…")` (microprofile-openapi): Sie erscheinen in `/q/swagger-ui`. Der Vertrag wird bei jedem Start neu erzeugt.
4. **Die Tests**: Kopieren Sie [`NotesResourceTest`](src/test/java/io/gluonify/source/NotesResourceTest.java). `@TestSecurity(user = "ada", roles = {"shop:write"})` legt die Identität eines Tests fest; ohne Annotation ist es ein Aufruf ohne Token (erwartet: 401).
5. **Die HTTP-Codes**: 201 + `Location` beim Anlegen, 204 ohne Body, 400 bei ungültigem Body (Hibernate Validator), 401 ohne Token, 403 ohne die passende Rolle, 404 bei unbekannter Kennung. Fehler liefern `{"error": "…"}`.

**Der Speicher** liegt hinter dem Interface [`NoteStore`](src/main/java/io/gluonify/source/notes/NoteStore.java): Die Ressource weiß nicht, wo die Daten liegen. Für Ihren eigenen Speicher (eine andere Datenbank, ein anderer Ordner) implementieren Sie das Interface und fügen in [`NoteStores`](src/main/java/io/gluonify/source/notes/NoteStores.java) einen Fall hinzu.

## 5. Eine Oberfläche mit Quinoa bauen

[Quinoa](https://quarkus.io/extensions/io.quarkiverse.quinoa/quarkus-quinoa/) baut ein Webprojekt (hier Vue 3 + Vite, in `src/main/webui`) und liefert es **über dieselbe ausführbare Datei** wie die API aus: eine einzige Datei zu deployen, ein einziger Origin (kein CORS).

- **Entwickeln**: `mvn quarkus:dev` startet auch den Vite-Server (Port 5173, Hot-Reload der Oberfläche); Quarkus liefert die API. Öffnen Sie <http://localhost:8080>.
- **Die API aufrufen**: relative Adressen (`fetch('/api/notes')`), siehe [`src/api.js`](src/main/webui/src/api.js). Das Charm-Token stammt aus der Anmeldung ([`src/auth.js`](src/main/webui/src/auth.js), siehe [§6](#6-authentifizierung-die-tokens-von-charm)), wird für den Tab aufbewahrt (`sessionStorage`) und als `Authorization: Bearer` mitgeschickt.
- **Die Routen der Oberfläche**: `quarkus.quinoa.enable-spa-routing=true` liefert für eine unbekannte Adresse `index.html` zurück (nützlich mit vue-router). Aber **eine unbekannte API-Adresse darf nicht die Oberfläche zurückgeben**: `quarkus.quinoa.ignored-path-prefixes=/api,/hooks,/q` (bereits gesetzt). Wenn Sie ein API-Präfix hinzufügen, tragen Sie es hier ein.
- **Bauen**: `mvn package` führt `npm install` und dann `npm run build` aus; `dist/` wird in die ausführbare Datei eingebettet. Ohne Oberfläche: `-Dquarkus.quinoa=false`.
- **Sprachen (i18n)**: Die Oberfläche gibt es auf Englisch (Standard), Französisch, Spanisch, Italienisch und Deutsch. In den Komponenten steht kein Text: Jeder Text ist ein Schlüssel in [`src/i18n/`](src/main/webui/src/i18n) (`en.json`, `fr.json`, `es.json`, `it.json`, `de.json`), gelesen mit `t('Schlüssel', { Parameter })` (ein kleines Hilfsmittel in `index.js`, ohne Abhängigkeit). Die Sprachauswahl in der Kopfzeile merkt sich die Wahl (`localStorage`); ohne Wahl wird die Browsersprache verwendet, wenn sie eine der fünf ist, sonst Englisch; `<html lang>` folgt. Um eine Sprache hinzuzufügen: Kopieren Sie `en.json` nach `<Code>.js` und übersetzen Sie die Werte (gleiche Schlüssel), importieren Sie die Datei dann in `index.js` (`MESSAGES` und `LANGUAGES`). Vom API zurückgegebene Fehlermeldungen werden unverändert angezeigt; die zu den Codes 401 und 403 sind übersetzt.
- **Die Oberfläche testen**: `cd src/main/webui && npm install && npm test` (vitest + jsdom, simuliertes `fetch`: siehe `App.test.js`). Mit `quarkus.quinoa.run-tests=true` startet `mvn package` sie ebenfalls.
- **Caching**: Die Dateien in `dist/assets` tragen einen Fingerabdruck im Namen (unveränderlich); `index.html` wird mit `Cache-Control: no-cache` ausgeliefert (Einstellung `ui-entry`).

Eine andere Technologie (React, Svelte …): Ersetzen Sie den Inhalt von `src/main/webui`; Quinoa verlangt nur eine `package.json` mit den Skripten `dev` und `build` sowie einen Ausgabeordner (`quarkus.quinoa.build-dir`).

## 6. Authentifizierung: die Tokens von Charm

Die API ist **ohne Token geschlossen**. Sie erwartet ein Bearer-Token (JWT), ausgestellt von **gluonify-charm**, dem Identitätsanbieter von Gluonify (OpenID Connect, ES256):

```
Authorization: Bearer <token>
```

Der Dienst **erzeugt** nie ein Token: Er **prüft** welche (Modus `quarkus.oidc.application-type=service`). Was er kontrolliert:

| Kontrolle | Einstellung | Wert |
|---|---|---|
| Signatur | Schlüssel von Charm, gelesen unter `${GLUONIFY_SERVICE_CHARM_URL}/realms/<realm>`: `org-<org>` für eine Anwendung einer Organisation (`GLUONIFY_OIDC_REALM`, von der Plattform injiziert), sonst `gluonify` | `GLUONIFY_SERVICE_CHARM_URL` wird von der Plattform bereitgestellt, wenn die Anwendung mit `"uses": ["charm"]` deployt wird |
| Aussteller (`iss`) | `quarkus.oidc.token.issuer` | `GLUONIFY_SOURCE_OIDC_ISSUER`, sonst `GLUONIFY_OIDC_ISSUER` (von der Plattform injiziert); standardmäßig leer: der Aussteller, den Charm für den Realm in seinem Discovery-Dokument bekannt gibt. Ein Token eines anderen Ausstellers oder ohne Aussteller erhält 401. Wenn gesetzt, muss der Wert genau der Aussteller von Charm sein (`https://<öffentliche Adresse von Charm>/realms/<realm>`), niemals `any` |
| Audience (`aud`) | `quarkus.oidc.token.audience` | `GLUONIFY_SOURCE_OIDC_AUDIENCE`, sonst `GLUONIFY_OIDC_AUDIENCE` (von der Plattform injiziert: `gluonify-<name>`, also `gluonify-gluonify-source` für eine als `gluonify-source` bereitgestellte Anwendung); außerhalb der Plattform der Projektname (`gluonify-source`) |
| Ablauf | automatisch | kurzlebige Tokens |
| Rollen | Claim `roles` | `source:read` (lesen), `source:write` (schreiben): siehe `@RolesAllowed`; das Präfix `gluonify:` ist der Plattform vorbehalten (Charm lehnt es für Rollen einer Anwendung ab) |

**Wenn sich die öffentliche Adresse von Charm ändert, starten Sie die Anwendung neu**: Der bekannt gegebene Aussteller wird nur einmal gelesen, wenn die Anwendung Charm zum ersten Mal erreicht; Tokens des neuen Ausstellers werden bis dahin abgelehnt (401). Ist die Variable gesetzt, tragen Sie auch dort den neuen Aussteller ein.

**Charm über das interne TLS der Plattform**: Ist die Dienstadresse von Charm (`GLUONIFY_SERVICE_CHARM_URL`) `https://`, so ist sein Zertifikat von der internen Zertifizierungsstelle des Clusters signiert, die das JDK nicht kennt. Nichts zu konfigurieren: Die Plattform gibt jeder Instanz diese Stelle als Datei (`GLUONIFY_CA_FILE`), und das SDK (`gluonify-plasma-quarkus` 0.7.5 oder neuer, über `gluonify-plasma-quarkus-tls`) definiert daraus die TLS-Konfiguration `gluonify-root` und weist sie dem OIDC-Tenant zu, dessen `quarkus.oidc.auth-server-url` die Dienstadresse von Charm ist (`quarkus.oidc.tls.tls-configuration-name=gluonify-root`, sofern Sie keine eigene setzen). Nur dieser Tenant vertraut der internen Wurzel; jeder andere Server behält die Zertifizierungsstellen des JDK. Ohne die Datei oder mit Charm über einfaches `http://` ändert sich nichts (`InternalRootTrustTest`).

**Ein Test-Token erhalten.** Welches Token akzeptiert wird, hängt davon ab, wo die Anwendung läuft:

- **Für eine Organisation bereitgestellt** (wie mit den Spezifikationen in `deploy/`): nur ein Token ihres Realms `org-<org>`, und nur die Anmeldung liefert eines. Öffnen Sie `https://<name>.<zone>/`, melden Sie sich mit einem Benutzer des Realms an, der `source:read` und `source:write` hat, und kopieren Sie das Token aus dem Header `Authorization` einer Anfrage an `/api` (Netzwerk-Tab der Entwicklerwerkzeuge des Browsers). Es ist kurzlebig und so vertraulich wie ein Passwort. Ein Token von `POST /v1/tokens` gehört zum Plattform-Realm: Diese Anwendung beantwortet es mit 401.
- **Außerhalb der Plattform, mit dem Plattform-Realm** (ohne `GLUONIFY_OIDC_REALM`, Standard-Audience): Der Plattformadministrator stellt eines mit dem Administrations-Token von Charm aus (`APP_URL`: die Adresse Ihrer Anwendung):

```bash
curl -s -X POST "$CHARM_URL/v1/tokens" -H "Authorization: Bearer $GLUONIFY_CHARM_ADMIN_TOKEN" -H 'Content-Type: application/json' \
  -d '{"sub":"ada","audience":"gluonify-source","ttlSeconds":3600,"roles":["source:read","source:write"]}'
# -> {"token": "eyJ…"}
curl -s "$APP_URL/api/notes" -H "Authorization: Bearer eyJ…"
```

Ein abweichender Audience-Wert (`"audience": "other"`) ergibt **401**; ein gültiges Token ohne die passende Rolle ergibt **403**.

### Anmeldung aus der Oberfläche (Anmeldeseite von Charm)

Die Oberfläche fragt nie nach einem Passwort und lässt nie ein Token einfügen. Sie ist ein **öffentlicher OpenID-Connect-Client** von Charm (Autorisierungscode + PKCE S256, kein Geheimnis im Browser), gebaut auf dem gemeinsamen Kit `@gluonify/ui` (`createAuth`, dieselbe Anmeldung wie die Konsolen der Plattform), eingebettet in [`src/main/webui/vendor/gluonify-ui`](src/main/webui/vendor/gluonify-ui), damit ein Klon allein baut (aktualisieren mit `gluonify-ui/scripts/sync-vendor.sh <dieses Repository> src/main/webui`, nie von Hand):

1. Die Seite fragt `GET /api/auth-config` (öffentlich): die Client-ID, die **öffentlichen** Adressen von Charm (`/authorize`, `/token`, `/logout`) und `signInRequired` (falsch unter `mvn quarkus:dev`: dort verlangt die API kein Token, die Oberfläche zeigt also alles).
2. **Anmelden** schickt den Browser auf die Seite von Charm: die Person gibt Benutzername und Passwort **dort** ein, nie in der Anwendung. Charm schickt den Browser zur Oberfläche zurück (`https://<Adresse der Oberfläche>/?code=…&state=…`).
3. Die Oberfläche prüft `state`, tauscht den Code mit ihrem PKCE-Verifier bei `/token` von Charm und erhält ein Token mit der Audience `gluonify-<name>` (`gluonify-source` außerhalb der Plattform), dessen Claim `roles` die Rollen des Kontos trägt (`source:read`, `source:write`). Das Token wird für den Tab aufbewahrt (`sessionStorage`), vor Ablauf mit dem Refresh-Token erneuert und als `Authorization: Bearer` an `/api` gesendet.
4. **Abmelden** vergisst das Token, benachrichtigt die anderen Tabs und beendet die Sitzung bei Charm (`/logout` mit `id_token_hint`). Ein 401 der API (Token abgelaufen oder widerrufen) zeigt wieder die Anmeldung.

Abgemeldet zeigt die Seite nur eine kurze Erklärung und die Schaltfläche **Anmelden**: Notizen, Dokumente und der Plattformabschnitt brauchen alle ein Token.

**Die Anmeldung funktioniert ohne jede Konfiguration, sobald die Anwendung auf der Plattform bereitgestellt ist.** Eine Anwendung, die `"uses": ["charm"]` angibt (Bup leitet es aus dem Code ab), erhält einen eigenen öffentlichen Charm-Client, `app-<name>`, den die Plattform anlegt und aktuell hält: seine Weiterleitungen sind genau die Adressen der Anwendung (`https://<name>.<zone>/` und die Routen ihrer Domains), seine Audience ist `gluonify-<name>`. Die Plattform setzt `GLUONIFY_OIDC_CLIENT_ID`, `GLUONIFY_OIDC_ISSUER` (öffentlicher Aussteller), `GLUONIFY_OIDC_PUBLIC_URL` (öffentliche Adresse von Charm) und `GLUONIFY_OIDC_AUDIENCE`, die Standardwerte unten; die Variablen `GLUONIFY_SOURCE_OIDC_*` haben weiterhin Vorrang. **Für eine Anwendung einer Organisation** (seit dem 2026-10-19) liegt der Client im Realm ihrer Organisation, `org-<org>`: Der Aussteller ist `https://<charm>/realms/org-<org>`, die Benutzer sind die, die die Organisation in diesem Realm verwaltet (keine Gluonify-Konten), die Plattform setzt zusätzlich `GLUONIFY_OIDC_REALM` (`org-<org>`, der Realm, dessen Discovery und Schlüssel die API über `GLUONIFY_SERVICE_CHARM_URL` liest), und die Oberfläche nutzt die Endpunkte des Realms (`/realms/org-<org>/protocol/openid-connect/auth`, `/token`, `/logout`). Legen Sie die Rollen `source:read` und `source:write` im Realm an und weisen Sie sie seinen Benutzern zu.

| Einstellung | Variable | Wert |
|---|---|---|
| `source.auth.client-id` | `GLUONIFY_SOURCE_OIDC_CLIENT_ID` | der Charm-Client dieser Oberfläche (zum Beispiel `source-ui`); leer: keine Schaltfläche *Anmelden*, die Seite nennt die Variable; Standard `GLUONIFY_OIDC_CLIENT_ID` (von der Plattform gesetzt) |
| `source.auth.charm-url` | `GLUONIFY_SOURCE_CHARM_PUBLIC_URL` | die **öffentliche** Adresse von Charm, die der Browser erreicht; leer: abgeleitet aus `GLUONIFY_SOURCE_OIDC_ISSUER` (`https://gluonify.lan/realms/gluonify` → `https://gluonify.lan`). Nie `GLUONIFY_SERVICE_CHARM_URL`: das ist eine interne Adresse |
| `source.auth.scope` | `SOURCE_AUTH_SCOPE` | `openid profile` (das Kit ergänzt `offline_access` für das Refresh-Token) |

**Überschriebener Aussteller und Realm der Organisation.** Die Schlüssel, die die Tokens prüfen, kommen immer aus dem Realm von `quarkus.oidc.auth-server-url` (`GLUONIFY_SOURCE_OIDC_REALM`, sonst `GLUONIFY_OIDC_REALM`, für eine Anwendung einer Organisation injiziert), während `GLUONIFY_SOURCE_OIDC_ISSUER` den Aussteller ersetzt, den die Tokens tragen müssen. Ist ein Realm gesetzt und die Überschreibung nicht der Aussteller dieses Realms (`<öffentliche oder interne Adresse von Charm>/realms/<realm>`, verglichen ohne abschließenden Schrägstrich, Standardport und Groß-/Kleinschreibung von Schema und Host), schreibt die Anwendung **beim Start eine Warnung** (`IssuerOverrideCheck`) mit den beiden Variablen und den Realm-Teilen und startet trotzdem mit der Überschreibung: jedes Token des Realms wird abgelehnt. Entfernen Sie die Überschreibung oder setzen Sie sie auf den Aussteller des Realms. Nichts davon erreicht einen Client. Verwenden Sie niemals `any`: Quarkus prüft dann keinen Aussteller, und die Anwendung schreibt beim Start eine Warnung (`oidc=any-issuer`). Nicht geprüft: die Überschreibung der Zielgruppe (die Zielgruppe `gluonify-<app>` hängt nicht vom Realm ab).

**Außerhalb der Plattform, oder für einen anderen Client**, ihn selbst registrieren (einmal, durch die Administration der Plattform) und `GLUONIFY_SOURCE_OIDC_CLIENT_ID` setzen: ein öffentlicher Client, dessen einzige Weiterleitung (auch nach der Abmeldung) genau die Adresse der Oberfläche ist, abschließender Schrägstrich inbegriffen, und dessen Audience die der Anwendung ist. Charm nimmt Aufrufe anderer Herkunft an `/token` nur von den Herkünften registrierter Weiterleitungen an.

```bash
curl -s -X PUT "$CHARM_URL/v1/admin/clients/source-ui" -H "Authorization: Bearer $GLUONIFY_CHARM_ADMIN_TOKEN" -H 'Content-Type: application/json' \
  -d '{"name":"Source","redirectUris":["https://source.<zone>/"],"postLogoutRedirectUris":["https://source.<zone>/"],"audiences":["gluonify-source"],"scopes":["openid","profile","email","offline_access"],"accessTtl":3600}'
```

**Die Rollen** `source:read` und `source:write` werden den Konten gegeben, Kundenkonten inbegriffen (die Rollen einer Anwendung sind keine `gluonify:*`, Charm erlaubt also, sie anzulegen und zu vergeben): `PUT /v1/admin/roles/source:read` (und `source:write`), dann `PUT /v1/admin/users/<id>/roles`. Charm schreibt alle Rollen des Kontos ins Token: nach einer Änderung ab- und wieder anmelden.

**Lokal** stellt das Profil `dev` die Identität »dev« bereit (siehe [`DevAuthentication`](src/main/java/io/gluonify/source/security/DevAuthentication.java)); **in den Tests** `@TestSecurity`. Niemals eine solche Identität in der Produktion: Sie wird nur im Profil `dev` kompiliert.

**Was das Log nie enthält.** Ein abgelehntes Token und ein unlesbarer Anfragetext werden nicht ins Log geschrieben, auch nicht, wenn das ganze Log auf DEBUG steht (`QUARKUS_LOG_LEVEL=DEBUG`): `application.properties` hält die Kategorien zurück, die sie schreiben würden, `io.quarkus.oidc.runtime.OidcProvider` (ERROR), `io.vertx.ext.web.RoutingContext`, `io.quarkus.oidc.runtime.OidcProviderClientImpl`, `io.quarkus.oidc.common.runtime.OidcCommonUtils`, `org.jboss.resteasy.reactive.server.handlers.RequestDeserializeHandler` und `WebApplicationException` (INFO). Die Anfrage wird weiterhin abgelehnt (401, 400). Setzen Sie keine dieser Kategorien über ihren Namen herab, auch nicht kurz über eine Umgebungsvariable: Tokens und Teile von Anfragen stünden wieder im Log. Behalten Sie diese Zeilen in Ihrer eigenen Anwendung bei.

## 7. Anbindung an die Gluonify-Dienste

Eine Anwendung auf Gluonify ist **isoliert**: eigenes Konto, eigenes Netzwerk, ein reduziertes Dateisystem. Sie erreicht nur, was sie **deklariert** (`"uses"`), und erhält ihre Konfiguration **über die Umgebung**. Hier jeder Dienst, mit der Stelle im Code.

**Keine Konfiguration für die Dienste, die das SDK abdeckt.** Das Gluonify-SDK findet selbst, wo ein Dienst liegt und welches Token vorzulegen ist: Die Plattform liefert die Adresse und das Token der Anwendung (`"uses"`), `gluonify login <Zone>` tut dasselbe auf Ihrem Rechner, und `GluonifyTestServices` ersetzt die Dienste in den Tests. Heute deckt das SDK **Crystallon** ab (siehe [Dokumente](#documents-crystallon)); Gdown und Charm sind noch nicht abgedeckt und bleiben per URL konfiguriert (`source.graph.url`, `quarkus.oidc.auth-server-url`): Sie folgen.

| Dienst | Was er bietet | Wie die Anwendung ihn nutzt | In diesem Repository |
|---|---|---|---|
| **Top** (Tresor) | Konfiguration und Geheimnisse pro Anwendung | mit `"top": true` kommen die Schlüssel des eigenen Namensraums `<uuid>.app` Ihrer Anwendung als `APP_<SCHLÜSSEL>` an; `${app.gluonify.gdown.password}` in `application.properties` | `source.graph.password`, `source.webhook.key` |
| **Charm** (Identität) | kurzlebige JWT-Tokens | `"uses": ["charm"]` → `GLUONIFY_SERVICE_CHARM_URL`; `quarkus-oidc` prüft die Tokens | [§6](#6-authentifizierung-die-tokens-von-charm) |
| **Gdown** (Graphdatenbank) | replizierte Datenbank (Raft), Cypher über HTTP | `"uses": ["gdown"]` → `GLUONIFY_SERVICE_GDOWN_URL`; ein lokales Gdown-Konto | [`GraphNoteStore`](src/main/java/io/gluonify/source/notes/GraphNoteStore.java) |
| **Verteilte Dateien** | `/distributed/std`: dauerhaft, von allen Replikaten geteilt, 2 Kopien | `"distributed": ["std"]` beim Deployment | [`FileNoteStore`](src/main/java/io/gluonify/source/notes/FileNoteStore.java) |
| **Andere Anwendungen** | Dienst-zu-Dienst-Aufruf | `"uses": ["other"]` → `GLUONIFY_SERVICE_OTHER_URL` | [`PlatformResource.ping`](src/main/java/io/gluonify/source/platform/PlatformResource.java) |
| **Photon** (API-Gateway) | signierte Webhooks, Umwandlung XML / SOAP / Formular → JSON, Wiederholung | Photon liefert an `…/hooks/events`; Ihr Dienst bestätigt mit 2XX | [`WebhookResource`](src/main/java/io/gluonify/source/platform/WebhookResource.java) |
| **Crystallon** (PDF-Dokumente) | Rechnungen, Angebote und Briefe als PDF/A aus Vorlagen, die in seinem Editor gezeichnet werden; Java-Client des SDK, generierter Code | optional, **ohne Konfiguration**: nichts zu deklarieren (von Bup gebaut, wird `?crystallon` aus dem SDK abgeleitet), und das SDK (`gluonify-plasma-quarkus`) findet die Adresse und das eigene Token der Anwendung (Rolle `gluonify:crystallon:render`); auf Ihrem Rechner `gluonify login` | [`DocumentsResource`](src/main/java/io/gluonify/source/documents/DocumentsResource.java), [Details](#documents-crystallon) |
| **Field** | statische Sites (ZIP), auf Ihrer Domain ausgeliefert | nichts zu programmieren: Eine Site wird als ZIP hochgeladen | — |
| **Higgs** (Orchestrator) | Domains, automatische HTTPS-Zertifikate, Routen, Richtlinien (Token, Limits, CORS, Adressen) | `PUT /domains/<name>` | `deploy/domain.json` |

### Konfiguration und Geheimnisse (Top)

- Ein **nicht geheimer** Wert: in `"env"` des Deployments (`deploy/appspec.json`): `"SOURCE_STORE": "files"`. Er wird im Zustand des Clusters gespeichert.
- Ein **geheimer** Wert (Passwort, API-Schlüssel): im **Tresor** (Top, Namensraum `<uuid>.app` Ihrer Anwendung). Der Schlüssel `GLUONIFY_GDOWN_PASSWORD` kommt als Variable `APP_GLUONIFY_GDOWN_PASSWORD` an und wird mit `${app.gluonify.gdown.password}` gelesen. Fordern Sie diesen Namensraum mit `"top": true` in der Anwendungsspezifikation an: Nur dieser von der Steuerungsebene zugewiesene Namensraum `<uuid>.app` fügt das Präfix `APP_` hinzu. Mit einem literalen `"topNamespace"` (zum Beispiel `"gluonify-source"`, die einzige Option des Builders) kommen die Schlüssel **ohne Präfix** an, so wie sie im Tresor heißen (`GLUONIFY_GDOWN_PASSWORD` bleibt `GLUONIFY_GDOWN_PASSWORD`): Benennen Sie sie nach den gelesenen Eigenschaften (zum Beispiel `SOURCE_GRAPH_PASSWORD`). **Niemals** im Repository: Der Builder lehnt ein Klartext-Passwort ab (Regel R-SECRET), und `ConformityTest` sagt es Ihnen vorher.
- **Einen Wert zu speichern startet nichts neu**: Lösen Sie nach der Änderung mehrerer Schlüssel **ein** Redeployment aus (`POST /apps/<name>/redeploy`); die Replikate starten nacheinander neu, ohne Unterbrechung, wenn Sie zwei oder mehr haben.
- Variablen, die die Plattform **immer** hinzufügt: `QUARKUS_HTTP_PORT` und `QUARKUS_HTTP_HOST`, `GLUONIFY_ENVIRONMENT` (die Umgebung: SBX, QUA, PRD …), `GLUONIFY_REPLICA` (Rang des Replikats: 1, 2 …), `GLUONIFY_SELF_URL` (Adresse dieser Instanz). Sie werden von [`PlatformResource`](src/main/java/io/gluonify/source/platform/PlatformResource.java) gelesen und angezeigt (`GET /api/platform`, niemals ein Geheimnis).

### Gesundheit: `/q/health/ready` und `/q/health/live`

Die Plattform sendet Verkehr nur an Instanzen, deren **`/q/health/ready`** mit 200 antwortet, und startet jene neu, deren **`/q/health/live`** wiederholt fehlschlägt. `quarkus-smallrye-health` ist **obligatorisch** (der Builder kontrolliert es: Regel R-SANTE). [`StoreHealth`](src/main/java/io/gluonify/source/notes/StoreHealth.java) macht die Instanz nur »bereit«, wenn der Speicher antwortet. Halten Sie »lebendig« unabhängig von externen Diensten: Ein Ausfall von Gdown darf die Anwendung nicht in eine Neustartschleife schicken.

### Daten in Gdown (`source.store=gdown`)

**Am einfachsten: eine dedizierte Datenbank.** Nichts zu deklarieren: `application.properties` liest `${GLUONIFY_GDOWN_DATABASE}`, `${GLUONIFY_GDOWN_USER}` und `${GLUONIFY_GDOWN_PASSWORD}`, daher **leitet** der Builder `"gdownDatabase": true` **ab** (Build-Feld `gdownDatabaseReason`; `"gdownDatabase": false` in `gluonify.json` schaltet es ab), und `source.store=auto` wechselt zu `gdown`, sobald `GLUONIFY_GDOWN_DATABASE` bereitgestellt wird (sonst Speicher; `SOURCE_STORE` erzwingt einen Wert): Die Plattform legt eine eigene Datenbank für die Anwendung an (eigene Raft-Gruppe, eingeschränktes Konto) und liefert `GLUONIFY_GDOWN_DATABASE`, `GLUONIFY_GDOWN_USER`, `GLUONIFY_GDOWN_PASSWORD` und den Netzwerkzugang (`GLUONIFY_SERVICE_GDOWN_URL`); mehr ist nicht zu tun. Die Datenbank wird mit der Anwendung **nie gelöscht**.

Ein einsatzbereites Beispiel steht in [`deploy/appspec-graph.json`](deploy/appspec-graph.json).

**Von Hand** (gemeinsame Datenbank, eigene Namen):

1. Deployen Sie mit `"uses": ["gdown"]` (das **öffnet** auch das Netzwerk zu Gdown) und `SOURCE_STORE=gdown`.
2. Ein Administrator legt die Datenbank und das Konto der Anwendung an ([`deploy/gdown-setup.cypher`](deploy/gdown-setup.cypher): Datenbank `source`, eingeschränkte Rolle, Konto `notes`).
3. Legen Sie `GLUONIFY_GDOWN_USER` (= `notes`) und `GLUONIFY_GDOWN_PASSWORD` im Tresor ab.

Die HTTP-API von Gdown: `POST <url>/db/<datenbank>/query` mit `{"statement": "…", "parameters": {…}}` und Basic-Authentifizierung; Antwort `{"columns": […], "rows": [[…]], "stats": {…}}`. **Immer Parameter** (`$id`, `$title`), niemals einen Wert in die Anweisung einkleben (Injection). Eine **Map** ist nicht als Eigenschaft eines Knotens speicherbar: Speichern Sie Skalare, Listen von Skalaren oder das JSON als Text. Gdown kann auch benannte Cypher-Abfragen als REST-API veröffentlichen (OpenAPI-Verträge, Tokens, Limits): siehe [gluonify.io](https://gluonify.io).

### Verteilte Dateien (`source.store=files`)

Deployen Sie mit `"distributed": ["std"]`: `/distributed/std` erscheint, von allen Replikaten auf allen Knoten geteilt, mit 2 Kopien auf den Speicherknoten. **Regeln** (sie erklären die Form von [`FileNoteStore`](src/main/java/io/gluonify/source/notes/FileNoteStore.java)):

1. **Niemals eine Datei neu schreiben oder einen Ordner umbenennen, der gerade geschrieben wurde**: Schreiben Sie **neue** Dateien unter ihrem endgültigen Namen (deshalb ist eine Notiz unveränderlich); Löschen ist erlaubt.
2. **Die Liste eines Ordners kann ~3 Sekunden Verzögerung** gegenüber einem anderen Replikat haben: Eine auf Replikat A angelegte Notiz kann einen Moment brauchen, bis sie auf B erscheint.
3. Eine Datei wird **beim Schließen** sichtbar; tolerieren Sie trotzdem eine fehlende, unvollständige oder beschädigte Datei. **Ein Datenträger, der nicht antwortet, ist keine fehlende Datei**: Nur „Datei nicht vorhanden“ (`NoSuchFileException`) bedeutet Abwesenheit, jeder andere E/A-Fehler wird weitergegeben (`Files.exists` und `Files.isDirectory` verbergen ihn: Sie antworten einfach `false`).
4. Standardmäßig keine Sperren zwischen Knoten (Option `distributedLocks`).
5. **Ein HTTP-Request-Body wird bis zum Ende gelesen**, sonst blockiert die wiederverwendete Verbindung.

### Webhooks von Photon empfangen

Photon empfängt die Nachrichten Ihrer Partner (prüft deren HMAC-Signatur, wandelt XML, SOAP oder Formular in JSON um) und **liefert** sie dann an Ihren Dienst. Zustellungsvertrag:

- **ein 2XX-Code bestätigt**; jeder andere Code (oder ein Ausfall) führt zur **Wiederholung** gemäß der Webhook-Richtlinie (`retry`) und danach zur Dead-Letter-Queue;
- also **antworten Sie schnell** und seien Sie **idempotent**: »mindestens einmal« bedeutet, dass dieselbe Nachricht zweimal ankommen kann. Der Header `X-Gluonify-Event-Id` ist der Schlüssel zur Deduplizierung; `X-Gluonify-Delivery-Attempt` zählt die Versuche; `X-Gluonify-Webhook-Id` benennt den Webhook. Der Arbeitsspeicher wird **nicht** zwischen Replikaten geteilt: Hier werden die Kennungen im über `source.store` gewählten Speicher abgelegt (Arbeitsspeicher, eine Datei pro Ereignis, mit `CREATE_NEW` in `/distributed/std/events` angelegt, oder ein durch eine Eindeutigkeitsbedingung geschützter Knoten in Gdown), sodass genau ein Replikat ein Ereignis annimmt. Eine Ausnahme: Zwischen zwei **Knoten** kennen die verteilten Dateien kein exklusives Anlegen (eine neue Datei wird nach etwa 1 s gesendet und bis zu 3 s später gesehen), sodass zwei Replikate auf zwei Knoten, die dasselbe Ereignis innerhalb dieser Sekunden empfangen, es beide verarbeiten können; wählen Sie Gdown, wenn das nicht vorkommen darf.
- Photon sendet **kein** Charm-Token: Schützen Sie den Einstiegspunkt mit einem Schlüssel, den Sie in das Ziel des Webhooks (`"headers": {"X-Api-Key": "…"}`, siehe [`deploy/photon-webhook.json`](deploy/photon-webhook.json)) und in den Tresor (`WEBHOOK_KEY`) legen. **Ohne konfigurierten Schlüssel ist der Empfänger geschlossen** (404).
- **bestätigen Sie nie ein Ereignis, das nicht verarbeitet ist**: Ein Ereignis wird als *empfangen* und nach Ihrer Verarbeitung als *verarbeitet* vermerkt, und nur ein verarbeitetes Ereignis ist ein Duplikat. Wird es nur einmal vermerkt, vor der Verarbeitung, geht es verloren, wenn die Instanz dazwischen anhält oder die Antwort des Speichers verloren geht: Photon stellt erneut zu und bekommt »Duplikat«. Was eine Zustellung als Antwort bekommt:

  | Das Ereignis ist | Antwort | Danach |
  |---|---|---|
  | neu oder vor 60 s oder mehr empfangen | `200` `accepted`, sobald Ihre Verarbeitung beendet ist | als verarbeitet vermerkt; genau eine von mehreren gleichzeitigen Zustellungen verarbeitet es |
  | vor weniger als 60 s empfangen | `503` | eine andere Zustellung verarbeitet es wahrscheinlich gerade: kein 2XX, denn wenn diese stirbt, muss Photon wiederkommen |
  | verarbeitet (oder von einer früheren Version dieses Beispiels vermerkt) | `200` `duplicate` | nichts wird wiederholt |
  | nicht vermerkt: Der Speicher ist ausgefallen, oder seine Antwort ging verloren | `503` | von einer späteren Zustellung übernommen |
  | Ihre Verarbeitung hat eine Ausnahme geworfen | `500`, ohne den Text der Ausnahme (ihre Klasse steht im Log) | bleibt *empfangen*: von der ersten Zustellung nach 60 s übernommen |

  Die 60 s sind `EventLedger.TAKE_OVER_AFTER`: die 30 s, die Photon auf eine Antwort wartet, die beiden Schreibvorgänge des Registers (je höchstens 10 s) und eine Reserve für die Uhren der Replikate. Erhöhen Sie den Wert, wenn Ihre Verarbeitung länger dauern kann. Photon wiederholt bei jedem Code außer 2XX, zu den Zeiten der `retry`-Richtlinie des Webhooks; `Retry-After` liest es nicht, deshalb wird keiner gesendet. Die Richtlinie muss deutlich über die 60 s hinausreichen (die 8 Versuche von `deploy/photon-webhook.json` dauern etwa 10 Minuten), sonst endet ein unterbrochenes Ereignis in der Dead-Letter-Queue, aus der Sie es erneut zustellen lassen können.

[`WebhookResource`](src/main/java/io/gluonify/source/platform/WebhookResource.java) zeigt das Ganze (Schlüssel in konstanter Zeit verglichen, Deduplizierung, unlesbares JSON → 400); schreiben Sie Ihre eigene Verarbeitung in [`SampleEventProcessing`](src/main/java/io/gluonify/source/platform/SampleEventProcessing.java).

**Ihre Verarbeitung muss es vertragen, zweimal ausgeführt zu werden.** Ein Ereignis kann nach einem Absturz, einem Fehler auf halbem Weg oder einem Ende, das nicht vermerkt werden konnte, erneut verarbeitet werden. Machen Sie sie über die Kennung des Ereignisses idempotent, die [`EventProcessing`](src/main/java/io/gluonify/source/platform/EventProcessing.java) erhält: Schreiben Sie Ihr Ergebnis unter dieser Kennung, in einer einzigen Transaktion (mit Gdown: `MERGE` und eine Eindeutigkeitsbedingung auf `Order.eventId`, denn beide können sich überschneiden).

```cypher
MERGE (o:Order {eventId: $eventId}) SET o.total = $total      // zweimal: eine Bestellung, dieselbe Summe
CREATE (:Order {total: $total})                               // zweimal: zwei Bestellungen
SET account.balance = account.balance + $total                // zweimal: doppelt gezählt
```

### Dokumente (Crystallon)

**Crystallon** erzeugt PDF-Dokumente (Rechnungen, Angebote, Briefe; auf Wunsch PDF/A-1B) aus einer **Vorlage**, die in seinem grafischen Editor gestaltet und dort mit ihrem Verlauf je Organisation aufbewahrt wird. Die Anwendung sendet ihre Daten (den *Payload*, ein JSON) und erhält das PDF. Es ist eine **optionale** Komponente der Plattform, dieser Code ist also zugleich das Beispiel einer optionalen Anbindung: [`DocumentsResource`](src/main/java/io/gluonify/source/documents/DocumentsResource.java) bietet `POST /api/documents/invoice`, das eine Rechnung aus der eigenen Domäne der Anwendung ([`InvoiceRequest`](src/main/java/io/gluonify/source/documents/InvoiceRequest.java)) entgegennimmt und `application/pdf` beantwortet.

**1. Die Abhängigkeit.** Eine Abhängigkeit bringt die ganze SDK-Seite mit: `gluonify-plasma-quarkus` (CDI-Standard-Beans: Man injiziert einen `CrystallonClient`; sie bringt `gluonify-plasma-services` mit, das Adressen und Token findet, und den Crystallon-Client). `gluonify-plasma-testing` (Test-Scope) liefert die simulierten Dienste für die Tests. Beide stehen in der `pom.xml` (hier bereits erledigt):

```xml
<dependency>
  <groupId>io.gluonify.plasma</groupId>
  <artifactId>gluonify-plasma-quarkus</artifactId>
  <version>${gluonify.sdk.version}</version>
</dependency>
<dependency>
  <groupId>io.gluonify.plasma</groupId>
  <artifactId>gluonify-plasma-testing</artifactId>
  <version>${gluonify.sdk.version}</version>
  <scope>test</scope>
</dependency>
```

Das SDK wird vom Maven-Repository von **gluonify-sea** geliefert (öffentlich lesbar: kein Konto zum Auflösen), zu Maven Central hinzugefügt, nicht an dessen Stelle; diese `pom.xml` schreibt seine Adresse als Eigenschaft `gluonify.sea.maven.url`, damit ein Mirror oder eine lokale Kopie sie ersetzen kann (`mvn verify -Dgluonify.sea.maven.url=file:///…`). Der Builder von Gluonify (Bup) deklariert dieses Repository für die Builds, die er ausführt, selbst. **Version**: Das SDK ist auf gluonify-sea veröffentlicht, mit `gluonify-plasma-quarkus` und `gluonify-plasma-testing`; `gluonify.sdk.version` ist `0.7.5` in `pom.xml` (0.7.4 oder neuer: `GET /q/usage`; 0.7.5 oder neuer: `gluonify-plasma-quarkus-tls`, der OIDC-Tenant vertraut dem internen TLS von Charm, §6), lokal muss nichts installiert werden. Seit 0.7.1 trägt jedes Client-Modul eine Markierung (`META-INF/gluonify/services/crystallon` in `gluonify-plasma-crystallon-client`), aus der der Builder `uses` ableitet. Mit Gradle: dieselben zwei Artefakte (`implementation` und `testImplementation`), ohne weitere Repositories außer Maven Central und gluonify-sea.

**2. Nichts zu deklarieren.** Von Bup gebaut, erhält die Anwendung `?crystallon` in ihren `uses`, ohne es zu schreiben: Bup liest die Markierung von `gluonify-plasma-crystallon-client` im Laufzeit-Classpath (SDK 0.7.1 und neuer) und fügt den Dienst als optional hinzu; [`gluonify.json`](gluonify.json) erwähnt ihn nicht. Von Hand deployt (`PUT /apps`: kein Build, also keine Ableitung), deklariert ihn die Spezifikation: `crystallon` in den `uses` von [`deploy/appspec.json`](deploy/appspec.json). In beiden Fällen gilt: Die Plattform **öffnet das Netz** zu Crystallon, und nur zu ihm, und liefert seine Adresse und das eigene Token der Anwendung. **In diesem Repository gibt es weder Eigenschaft noch URL noch Token**: Der Producer von `gluonify-plasma-quarkus` gibt dem Code einen `CrystallonClient` (der Jackson-3-Mapper der Anwendung, Adresse und Token vom SDK gefunden). [`Documents`](src/main/java/io/gluonify/source/documents/Documents.java) fragt nur, ob Crystallon verfügbar ist (`GluonifyServices.optional("crystallon")`), und injiziert den Client als `Instance<CrystallonClient>`. **Ohne das ist die Funktion aus und sonst ändert sich nichts**: Der Endpunkt antwortet 404 und sagt warum, `GET /api/platform` meldet `"documents": false`, die Oberfläche blendet den Abschnitt aus, die Anwendung startet und alle anderen Tests laufen ohne Crystallon. Wo die Anwendung läuft, entscheidet, wie das SDK Crystallon findet:

| Wo | Adresse | Token |
|---|---|---|
| auf der Plattform, `crystallon` in `uses` (von Bup abgeleitet oder in der Spezifikation deklariert) | geliefert (`GLUONIFY_SERVICE_CRYSTALLON_URL`) | das eigene Token der Anwendung (Datei vom Knoten-Agenten erneuert, bei jedem Aufruf neu gelesen) |
| Ihr Rechner, nach `gluonify login <Zone>` | die öffentliche Adresse, die die Zone veröffentlicht | Ihr Entwickler-Token, selbst erneuert |
| Tests | das simulierte Crystallon von `GluonifyTestServices.start()` | das Test-Token |
| sonst | keine: Die Funktion ist aus | |

**3. Das Token und die Rolle.** Crystallon verlangt ein Charm-Token mit der Audience `gluonify-crystallon`; die Rolle **`gluonify:crystallon:render`** genügt zum Rendern und Validieren (`convert` und `templates` braucht man nicht, um Dokumente zu erzeugen). Standardmäßig ruft die Anwendung Crystallon **mit ihrem eigenen Token** auf (Charm-Token, Subjekt `app:<Name>`, Audience `gluonify-crystallon`, Rolle `gluonify:crystallon:render`), das niemand von Hand ausstellt: Mit `crystallon` in `uses` (abgeleitet oder deklariert) lässt die Control-Plane (Higgs) es von Charm ausstellen, und der Agent des Knotens (Strange) schreibt es nach `/run/gluonify-tokens/crystallon.token` (schreibgeschützt in der Sandbox der Instanz) und erneuert es vor dem Ablauf (standardmäßig 900 s). Das SDK liest diese Datei **bei jedem Aufruf** neu: Eine Erneuerung braucht keinen Neustart, und der Aufruf funktioniert auch außerhalb einer Anfrage (Timer, Webhook, Nachrichtenwarteschlange). Das Token, das Sie an `/api/documents/invoice` senden, muss nur diese API öffnen (`source:read`). Zu wissen:

- Das Token der Anwendung trägt die Organisation der Anwendung (Claim `org`) oder, wenn sie keine hat, die Standardorganisation von Crystallon (`default`): Die Vorlage `Gluonify invoice` muss dort existieren, und dort installiert der Builder sie (Schritt 4);
- Wenn Crystallon das Token der Anwendung ablehnt, ist die Antwort ein 502 und kein 403: Der Aufrufer kann es nicht beheben, das Deployment schon (mit Bup und SDK 0.7.1 oder neuer bauen, das ihn ableitet, oder `crystallon` in den `uses` der Spezifikation deklarieren);
- Unter `mvn quarkus:dev` verlangt diese API kein Token, Crystallon aber schon: Führen Sie einmal `gluonify login gluonify.lan` (oder Ihre Zone) in Ihrem Browser aus, und das SDK verwendet Ihr Entwickler-Token und die öffentliche Adresse von Crystallon: keine Variable zu setzen.

**Das Token des Aufrufers weiterleiten (optional).** Soll Crystallon die **Person** sehen, die die Anwendung aufruft (ihre Rollen, ihre Organisation), statt der Anwendung, ersetzen Sie den Standard-Client durch einen eigenen: Ein Bean desselben Typs hat Vorrang vor dem Standard. Das Token der Person muss dann außer der Audience und der Rolle dieser Anwendung (`gluonify-source`, `source:read`) die Audience `gluonify-crystallon` und die Rolle `gluonify:crystallon:render` tragen (Charm packt mehrere Audiences in ein Token, höchstens 8; das Präfix `gluonify:` ist der Plattform vorbehalten, also stellt es der Administrator aus), und ein Aufruf außerhalb einer Anfrage hat kein Token zum Weiterleiten. Das funktioniert nur, wenn die Anwendung Tokens des Plattform-Realms akzeptiert: Crystallon akzeptiert nie ein Token von `org-<org>`, eine Anwendung einer Organisation behält also den Standard, ihr eigenes Token. Das ist nicht der Standard, und dieses Repository enthält es nicht:

```java
@Produces @Singleton   // a bean of your own replaces the default one
CrystallonClient crystallon(ObjectMapper mapper, JsonWebToken jwt) {          // tools.jackson.databind.ObjectMapper, io.quarkus.oidc / MicroProfile JWT
    return CrystallonClient.builder().endpoint(GluonifyServices.endpoint("crystallon"))
            .tokens(CrystallonTokens.forwarding(jwt::getRawToken))              // outside a request the supplier must return null
            .json(Jackson3Codec.of(mapper)).build();
}
```

```bash
curl -s -X POST "$CHARM_URL/v1/tokens" -H "Authorization: Bearer $GLUONIFY_CHARM_ADMIN_TOKEN" -H 'Content-Type: application/json' \
  -d '{"sub":"ada","audiences":["gluonify-source","gluonify-crystallon"],"ttlSeconds":3600,"roles":["source:read","gluonify:crystallon:render"]}'
```

**4. Die Vorlage und der generierte Code.** Das Beispiel ruft die Crystallon-Vorlage namens **`Gluonify invoice`** auf, und **die Vorlage liegt in diesem Repository**: [`crystallon/templates/gluonify-invoice.json`](crystallon/templates/gluonify-invoice.json) ist die Vorlage genau so, wie die Schaltfläche *Exportieren* des Crystallon-Editors sie schreibt (die vordefinierte Vorlage `invoice`, mit ihrem genauen `name` und ihrer `description` an der Wurzel). **Nichts von Hand anzulegen**: Wenn der Builder (Bup) eine Anwendung bereitstellt, die Crystallon nutzt, installiert er jede `crystallon/templates/*.json` in der Organisation, in der das Token der Anwendung rendert (`PUT /v1/templates/by-name/{name}` von Crystallon): beim ersten Mal angelegt, unverändert gelassen, wenn sie identisch ist, als neue Version gespeichert, wenn sich der Inhalt ändert, die erwarteten Daten aber gleich bleiben, und **nie überschrieben**, wenn sie andere Daten erwarten würde (`differs`). Der Build meldet jede Vorlage in seinem Feld `templates` und in seinem Protokoll; ein Fehler in diesem Schritt ist eine Warnung, nie eine gescheiterte Bereitstellung. Ohne den Builder (Bereitstellung von Hand, `mvn quarkus:dev` gegen einen Cluster) legen Sie die Vorlage in der Konsole von Crystallon an (`/crystallon/`; *Neue Vorlage* mit genau dem Namen `Gluonify invoice`), *importieren* die Datei und speichern. **Bearbeitet wird sie weiterhin in der Konsole**: Ändern Sie die Vorlage dort, *exportieren* Sie sie, ersetzen Sie die Datei und committen Sie sie. Crystallon **generiert** dann **den Java-Code** einer Vorlage: Records, die genau die Daten beschreiben, die sie liest, und eine Klasse, die sie aufruft. Öffnen Sie die Vorlage und ihren Tab **Code** (er verlangt zuerst das Speichern: Der Code wird aus der gespeicherten Version erzeugt), setzen Sie *Java-Paket* auf `io.gluonify.source.documents.generated` und *Klassenname* auf `GluonifyInvoice`, lassen Sie *Diese Version festlegen* ausgeschaltet (der Code rendert dann die aktuelle Version der Vorlage), dann *Herunterladen (zip)* oder *Kopieren*. Die drei Dateien in [`documents/generated/`](src/main/java/io/gluonify/source/documents/generated) sind genau diese Ausgabe (nur ein Kopfkommentar wurde ergänzt), erzeugt aus Version 0 der Vorlage (der Version, die der Builder aus der Datei anlegt):

- `GluonifyInvoicePayload`: ein Record je Objekt der Daten (`Sender`, `Recipient`, `Invoice`, `Item`, `Payment`); das Javadoc jeder Komponente sagt, ob sie Pflicht ist;
- `GluonifyInvoiceDocument`: die Fassade mit `render(payload)`, `render(payload, RenderOptions)` und `validate(payload)`; sie ruft die Vorlage **über ihren Namen** auf (in jeder Umgebung derselbe) und trägt die Konstanten `TEMPLATE_NAME`, `TEMPLATE_VERSION` und `SCHEMA_SHA256`;
- `package-info`.

**Neu generieren** (die Vorlage hat sich geändert und erwartet nun andere Daten: ihr `SCHEMA_SHA256` ist nicht mehr der der Fassade): im Tab Code mit denselben zwei Feldern erneut generieren und die drei Dateien ersetzen; niemals von Hand ändern. Der Compiler zeigt dann, was in [`InvoiceMapping`](src/main/java/io/gluonify/source/documents/InvoiceMapping.java) anzupassen ist, der einzigen Klasse, die die Form der Daten kennt. Ohne die Konsole kommt derselbe Code von der API (Rolle `gluonify:crystallon:templates`, nicht `render`): `GET /v1/templates/<id>/code?lang=java&package=io.gluonify.source.documents.generated&name=GluonifyInvoice`. Committen Sie die exportierte Vorlage und den neu generierten Code zusammen, damit beide immer dieselben Daten beschreiben. Eine Vorlage, die schon in Crystallon liegt und andere Daten erwartet, lässt der Builder unverändert (`differs`): Ändern Sie sie in der Konsole, oder löschen Sie sie, damit die nächste Bereitstellung sie neu anlegt.

**Stand.** Am 2026-10-11 auf dem Entwicklungscluster geprüft: Die Anwendung (SDK 0.7.1) hat die Rechnung 2026-0042 über das echte Crystallon mit ihrem eigenen Token gerendert (200, `application/pdf`, PDF/A-1B, eine Seite), mit einer von Hand in der Konsole angelegten Vorlage. **Noch nicht** durch einen echten Build geprüft: die automatische Installation der Vorlage durch den Builder (durch Tests gegen ein falsches Crystallon in gluonify-bup und gluonify-crystallon abgedeckt).

**Native Image.** Das SDK deklariert seine eigenen Records für die Reflection; **die der Daten sind Sache der Anwendung**. Der Wurzel-Record UND jeder verschachtelte Record jedes generierten Payloads stehen in [`DocumentsReflection`](src/main/java/io/gluonify/source/documents/DocumentsReflection.java) (`@RegisterForReflection`). Vergisst man einen, bricht nur die native Datei beim ersten Aufruf: `DocumentsReflectionTest` prüft es.

**5. Der Endpunkt.**

```bash
curl -s -X POST localhost:8080/api/documents/invoice -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' -o invoice.pdf -d '{
  "number": "2026-0042", "subject": "Website relaunch", "lang": "en",
  "customer": {"name": "Example Customer SA", "street": "Rue du Lac", "houseNumber": "7", "postalCode": "1003", "city": "Lausanne", "country": "CH"},
  "lines": [{"description": "Consulting, 12 hours", "quantity": 12, "unit": "h", "unitPrice": 160}]}'
```

`source:read` öffnet ihn. `date` (heute), `vatRate` (8,1 %) und `unit` (`pce`) haben Standardwerte; den Betrag jeder Zeile berechnet die Anwendung; `lang` (`en`, `fr`, `es`, `it`, `de`) ist optional, Währung, Land und Zeitzone sind die der Vorlage (CHF, CH, Europe/Zurich). Die Antwort ist das PDF (`200`, `application/pdf`, PDF/A-1B, `Content-Disposition: attachment` und die Header `X-Crystallon-Pages` und `X-Crystallon-Warnings`). Fehler haben den üblichen Body `{"error": "…"}`, dazu `code` und `path` (die Stelle des Problems in der Vorlage), wenn Crystallon sie liefert ([`DocumentErrors`](src/main/java/io/gluonify/source/documents/DocumentErrors.java)):

| Situation | Antwort |
|---|---|
| ungültige Anfrage (leere Nummer, keine Zeile, unbekanntes `lang`…) | 400; Crystallon wird nicht aufgerufen |
| kein Token, oder ohne `source:read` | 401 / 403 |
| Crystallon lehnt das Token der Anwendung ab (Rolle `gluonify:crystallon:render` fehlt, abgelaufen, `crystallon` fehlt in `uses` beim Deployment) | 502 (der Aufrufer kann es nicht beheben, das Deployment schon) |
| die Vorlage kann diese Daten nicht rendern (Crystallon 400 / 422) | 422, mit `code` und `path` |
| keine Vorlage dieses Namens für die Organisation des Tokens (Crystallon 404), Crystallon fehlerhaft (5XX), unerwartete Antwort, nicht erreichbar, Token der Anwendung nicht zu beschaffen | 502 |
| Crystallon zu langsam (30 s) | 504 |
| Crystallon nicht verfügbar | 404 |

**In der Oberfläche**: Ein Button *Beispielrechnung herunterladen* im Abschnitt *Dokumente* (nur sichtbar, wenn `GET /api/platform` `"documents": true` meldet) sendet das Token der angemeldeten Person (es muss nur diese API öffnen) und eine Beispielrechnung. [`DocumentsResourceTest`](src/test/java/io/gluonify/source/documents/DocumentsResourceTest.java) testet alles gegen das simulierte Crystallon des SDK (`GluonifyTestServices.start()` und `close()` in [`GluonifyTestServicesResource`](src/test/java/io/gluonify/source/documents/GluonifyTestServicesResource.java), nichts zu konfigurieren): den aufgerufenen Pfad (`/v1/templates/by-name/Gluonify%20invoice/render`), den Aufruf außerhalb einer Anfrage mit dem Token der Anwendung, die Nutzdaten und jeden Fehler oben.

### Eine andere Anwendung aufrufen

Deklarieren Sie sie in `"uses"`: Die Plattform stellt `GLUONIFY_SERVICE_<APP>_URL` bereit **und öffnet das Netzwerk** zu ihr (ohne `uses` erreicht die Anwendung sie nicht). Schreiben Sie die Adresse niemals fest in den Code: Lesen Sie die Variable (siehe `ping` in [`PlatformResource`](src/main/java/io/gluonify/source/platform/PlatformResource.java)). Rufen Sie sie mit [`AnswerDeadline`](src/main/java/io/gluonify/source/AnswerDeadline.java) auf, wie `ping` und `GraphNoteStore`: Die Frist einer JDK-Anfrage endet mit den Headern, ein Dienst, der sie sendet und dann verstummt, hielte Ihren Thread für immer fest; begrenzen Sie auch die Größe des Bodys (`BodyHandlers.limiting`) und geben Sie dem Client nie den Text einer JDK-Exception zurück. Die Grenzen hier: 64 KiB für das von `ping` gelesene Health-Dokument (darüber: 502), 8 MiB für eine Antwort von Gdown an den Notizspeicher (darüber: ein Fehler; erhöhen Sie `MAX_ANSWER_BYTES` in `GraphNoteStore`, wenn Sie größere Notizen oder längere Listen zulassen).

### Statische Sites und Domains

- **Field** liefert eine statische Site (ZIP) auf Ihrer Domain aus; in diesem Dienst ist nichts zu programmieren.
- **Ihre Domain**: `PUT /domains/<name>` auf der API von Higgs (siehe [`deploy/domain.json`](deploy/domain.json)) leitet einen Pfad zur Anwendung und wendet **Richtlinien** an: Charm-Token (Audience, Rollen), Ratenbegrenzungen, CORS, Adresslisten. Das HTTPS-Zertifikat wird automatisch bezogen. Das Beispiel setzt eine Ratenbegrenzung und keine Token-Richtlinie: Die Anwendung prüft ihre Tokens selbst. Die Token-Richtlinie (`auth`) akzeptiert nur Tokens des Plattform-Realms und verlangt auf dem Pfad `/` auch für die Seiten der Oberfläche ein Token: Fügen Sie sie weder für eine Anwendung mit Oberfläche hinzu noch für eine Anwendung einer Organisation, deren Benutzer Tokens von `org-<org>` haben. Wo sie passt (eine API für Tokens des Plattform-Realms), ist ihre Audience `gluonify-<name>`.

## 8. Bauen

```bash
mvn test                       # Java-Tests (229)
mvn package                    # JVM: target/quarkus-app/; baut auch die Oberfläche (Quinoa)
```

**Die native ausführbare Datei** (was Gluonify ausführt: eine Datei, ohne JVM):

```bash
docker build --target out --output type=local,dest=dist -f Dockerfile.build .
./dist/gluonify-source         # läuft auf diesem Linux, Port 8080
```

Die Datei `dist/gluonify-source` ist eine ausführbare **glibc**-Linux-Datei der Architektur Ihrer Docker-Installation (arm64 auf Apple Silicon, amd64 auf x86_64). Für die andere Architektur: `docker build --platform linux/amd64 …` (langsam: Emulation; siehe die Kommentare in `Dockerfile.build`).

Ohne Docker: `mvn package -Dnative` setzt eine installierte GraalVM (NIK 25) voraus.

**Die Normen der Plattform**: Nach dem Klonen kontrolliert der Builder von Gluonify das Projekt (`R-SANTE`, `R-SECRET`, `R-FICHIER-SENSIBLE`, `R-NATIF`, `R-IMAGE`, `R-ECOUTE`) und lehnt ein Repository ab, das sie nicht einhält. [`ConformityTest`](src/test/java/io/gluonify/source/ConformityTest.java) prüft sie **bei Ihnen**; behalten Sie ihn.

## 9. Deployen

Es gibt zwei Wege.

**A. Gluonify baut für Sie** (am einfachsten): Geben Sie dem Builder (**gluonify-bup**) die Git-Adresse:

```bash
curl -X POST "$BUP_URL/v1/builds" -H 'Content-Type: application/json' -H "X-Git-Token: $GIT_TOKEN" \
  -d '{"name":"gluonify-source","gitUrl":"https://github.com/VOUS/VOTRE-DEPOT.git","ref":"main","deploy":true,"replicas":2,"memoryMb":128,"topNamespace":"gluonify-source"}'
```

Der Builder klont, prüft die Konformität, kompiliert nativ, veröffentlicht die ausführbare Datei und deployt sie. Verfolgen Sie ihn: `GET /v1/builds/<id>` und `/logs`. (Ein Git-Push kann den Build auch per Webhook auslösen: `POST /v1/webhooks/git`.) Hinweis: Der Builder kennt nur `topNamespace`, daher kommen die Tresor-Schlüssel damit ohne Präfix an.

**Die Dienste, die der Builder deklariert.** Der Builder sendet `uses` und `gdownDatabase` an `PUT /apps/<Name>`. `uses` wird **beim Build abgeleitet**: Jedes Client-Modul des SDK trägt eine Markierung `META-INF/gluonify/services/<Dienst>`; Bup liest die Markierungen der JARs des Laufzeit-Classpaths (nur Gruppe `io.gluonify.plasma`) und fügt sie als optionale Dienste hinzu (hier `?crystallon`, aus `gluonify-plasma-crystallon-client`). Er führt sie mit den Diensten zusammen, die in der Build-Anfrage oder, wenn die Anfrage keine enthält, in der [`gluonify.json`](gluonify.json) im Wurzelverzeichnis des Repositorys deklariert sind (die Anfrage hat Vorrang; eine leere Liste in der Anfrage heißt „kein deklarierter Dienst“, die abgeleiteten kommen trotzdem hinzu). **Deklarieren Sie in `uses` nur, was das SDK nicht erkennt**: einen direkten HTTP-Aufruf einer anderen Anwendung, Charm für OIDC, Gdown über HTTP. Die Datei dieses Repositorys lautet daher `{"uses": ["charm", "gdown"]}`: Mit dem abgeleiteten `?crystallon` sind es dieselben Dienste wie in [`deploy/appspec.json`](deploy/appspec.json), was `DeploySpecsTest` prüft. Ohne die Datei würde ein Build die Anwendung ohne Netzwerk zu Charm und Gdown bereitstellen, denn `PUT /apps/<Name>` **ersetzt die gesamte Spezifikation**. `"gdownDatabase": true` müssen Sie nicht hinzufügen: Der Builder leitet es aus den Verweisen auf `GLUONIFY_GDOWN_DATABASE|USER|PASSWORD` in `application.properties` ab (`GET /v1/builds/{id}/effective-spec` zeigt die effektive `gluonify.json`); ein vorangestelltes `?` (`"?orders"`) kennzeichnet einen optionalen Dienst. Eine Anwendung, die Dienste nur über das SDK erreicht, braucht keine `gluonify.json`.

**B. Sie veröffentlichen die ausführbare Datei** selbst und deployen dann:

```bash
SHA=$(shasum -a 256 dist/gluonify-source | cut -d' ' -f1)
# veröffentlichen Sie dist/gluonify-source unter einer HTTPS-Adresse, dann:
curl -X PUT "https://api.$ZONE/apps/gluonify-source" -H "Authorization: Bearer $ADMIN" -H 'Content-Type: application/json' \
  -d @deploy/appspec.json     # nachdem Sie Ihre Adresse und Ihren Fingerabdruck in artifacts und Ihre Organisation in organization eingetragen haben
```

Die Anwendung ist dann unter `https://gluonify-source.<zone>` erreichbar (automatisches Zertifikat). Die Felder von [`deploy/appspec.json`](deploy/appspec.json):

| Feld | Aufgabe |
|---|---|
| `artifacts` | die ausführbare Datei pro Architektur: `URL#sha256=…` (der Fingerabdruck ist **Pflicht**, vom Knoten geprüft) |
| `replicas` | Anzahl der Instanzen (2 oder mehr: Updates ohne Unterbrechung) |
| `memoryMb` | Speicherobergrenze pro Instanz (eine native Anwendung kommt mit 64 bis 128 MB aus) |
| `organization` | Ihre Organisation (Kleinbuchstaben, Ziffern und `-`): Ihr Realm `org-<Organisation>` enthält die Benutzer und den Anmelde-Client. **Beim ersten Deployment Pflicht**, `uses: charm` ohne sie wird abgelehnt (400); danach bleibt sie erhalten, wenn sie fehlt. Nur ein Administrator kann sie setzen |
| `uses` | erreichbare Dienste, nach Anwendungsname (`charm`, `gdown`, `crystallon`…): `GLUONIFY_SERVICE_<APP>_URL` bereitgestellt, Netzwerk geöffnet; für `crystallon` auch das Token der Anwendung (`GLUONIFY_CRYSTALLON_TOKEN_FILE`). Beim Builder: aus den SDK-Modulen abgeleitet, dazu was `gluonify.json` oder die Build-Anfrage deklariert |
| `distributed` | `["std"]` für `/distributed/std` |
| `env` | **nicht geheime** Variablen; `${NAME}` und `${NAME:-default}` werden aufgelöst. Setzen Sie hier kein `GLUONIFY_SOURCE_OIDC_*`: Diese Variablen würden Aussteller, Audience und Client ersetzen, die die Plattform injiziert |
| `top` | `true`: Die Steuerungsebene weist der Anwendung ihren eigenen Tresor-Namensraum `<uuid>.app` zu, dessen Schlüssel als `APP_<SCHLÜSSEL>` ankommen |
| `gdownDatabase` | `true`: eine dedizierte Gdown-Datenbank für die Anwendung (eigene Raft-Gruppe, eingeschränktes Konto); `GLUONIFY_GDOWN_DATABASE`, `GLUONIFY_GDOWN_USER`, `GLUONIFY_GDOWN_PASSWORD` und `GLUONIFY_SERVICE_GDOWN_URL` werden bereitgestellt; nie mit der Anwendung gelöscht (siehe [`deploy/appspec-graph.json`](deploy/appspec-graph.json)) |
| `topNamespace` | Alternative: ein bestehender Tresor-Namensraum per Name; seine Schlüssel kommen **ohne Präfix** an (kein `APP_`) |
| `internal` | `true`: keine öffentliche Route (interner Dienst) |

Aktualisieren: dasselbe `PUT` (oder ein neuer Build); die Replikate werden **nacheinander** ersetzt. Neu starten ohne Änderung: `POST /apps/<name>/redeploy`. Logs: `GET /apps/<name>/logs`. Metriken: `/q/metrics`.

## 10. Testen

```bash
mvn test                                 # 229 Java-Tests
cd src/main/webui && npm install && npm test   # 53 Oberflächentests
```

| Test | Anzahl | Was er prüft |
|---|---|---|
| `NotesResourceTest` | 8 | 401 ohne Token, 403 ohne die passende Rolle, vollständiger Lebenszyklus, Validierung 400, 500 (nicht 404), wenn der Speicher nicht antwortet, OpenAPI, Gesundheit, Metriken |
| `AuthConfigResourceTest` / `AuthConfigConfiguredTest` | 2 + 1 | `GET /api/auth-config` ist öffentlich und ohne Client leer; die öffentlichen Adressen von Charm werden aus dem Aussteller abgeleitet, nie aus der internen Adresse `GLUONIFY_SERVICE_CHARM_URL` |
| `IssuerOverrideCheckTest` / `IssuerOverrideStartupTest` | 23 + 2 | `GLUONIFY_SOURCE_OIDC_ISSUER` gegenüber dem Realm: eine Startwarnung bei Abweichung (nur Variablen und Realm-Teile, keine Adresse), keine bei Übereinstimmung (Schreibweise, abschließender Schrägstrich, Standardport, öffentliche oder interne Adresse), ohne Realm oder ohne Überschreibung; ein fehlerhafter Wert warnt, ohne eine Ausnahme zu werfen; die Überschreibung gilt weiter und nichts erreicht einen Client; eine Warnung für `any` |
| `TokenIssuerTest` / `TokenIssuerRealmTest` / `TokenIssuerSetTest` | 5 + 2 + 1 | echt signierte Tokens gegen einen lokalen Ersatz für Charm: Ohne Aussteller-Variable startet die Anwendung und akzeptiert nur den Aussteller, den Charm bekannt gibt (Realm der Plattform, Realm einer Organisation), 401 für einen anderen oder fehlenden Aussteller; mit der Variable nur deren Wert |
| `TokenAlgorithmTest` | 1 | Charm signiert nur mit ES256: Eine Einschränkung des Token-Algorithmus in `application.properties`, die ihn ausschließt, wird abgelehnt |
| `RefusedTokenDebugLogTest` / `UnreadableInputLogTest` | 7 + 8 | ganzes Log auf DEBUG: keine Kategorie schreibt einen Teil eines Tokens (falsche Signatur, beschädigter Teil, andere Audience, kein JWT, akzeptiert), eines unlesbaren Anfragetexts oder eines Webhook-Schlüssels |
| `FileNoteStoreTest` | 15 | neue Dateien nie umbenannt, Reihenfolge, zwei Replikate im selben Ordner, fehlende oder beschädigte Dateien ignoriert, ein nicht antwortender Datenträger ist ein Fehler, auf das Verschwinden einer auf einem anderen Knoten gelöschten Notiz wird gewartet, Kennungen nie Pfade |
| `GraphNoteStoreTest` | 10 | gegen ein gefälschtes Gdown: Pfad, Authentifizierung, **parametrisierte** Anweisung, Lesen der Zeilen, Fehlschlag, stockender oder zu großer Body, gekürzte lange Fehlermeldung |
| `NoteStoresTest` | 3 | Wahl des Speichers: `auto` ergibt `gdown`, wenn `GLUONIFY_GDOWN_DATABASE` bereitgestellt wird, sonst `memory`; ein expliziter Wert hat Vorrang |
| `WebhookResourceTest` / `WebhookClosedTest` | 4 + 1 | Schlüssel, Bestätigung, **Idempotenz**, Ablehnungen; ohne Schlüssel geschlossen |
| `PlatformResourceTest` | 4 | Plattformvariablen gelesen, **kein Geheimnis zurückgegeben**, Dienst-zu-Dienst-Aufruf auf deklarierte Dienste beschränkt |
| `AnswerDeadlineTest` | 4 | die Frist umfasst den Body, die Ursache eines Fehlers bleibt erhalten, eine Anfrage ohne Frist wird abgelehnt |
| `ConformityTest` | 4 | die Normen des Builders, bei Ihnen |
| `EventLedgerTest` | 5 | Idempotenz-Register: genau ein Gewinner pro Ereignis (Speicher, Dateien mit zwei Replikaten, Eindeutigkeitsbedingung des Graphen, Graph-Fehler außer einem Duplikat weitergegeben) |
| `EventLedgerStatesTest` | 20 | die zwei Zustände eines Ereignisses in den drei Registern: empfangen ist kein Duplikat, ein aufgegebenes Ereignis wird von genau einer von mehreren gleichzeitigen Zustellungen übernommen, Ereignisse der früheren Version, Fehlercode von Gdown, ein nicht prüfbares Verarbeitungsende ist ein Fehler |
| `WebhookOutcomeTest` | 5 | was Photon als Antwort bekommt, wenn das Vermerken oder die Verarbeitung scheitert oder während eine andere Zustellung das Ereignis verarbeitet: nichts geht verloren |
| `DocumentsResourceTest` | 13 | gegen das **simulierte Crystallon des SDK** (`GluonifyTestServices`): PDF zurückgegeben, aufgerufener Pfad (`/v1/templates/by-name/Gluonify%20invoice/render`), **Token der Anwendung** (auch außerhalb einer Anfrage), gesendete Nutzdaten, Abbildung von 422 / 502, eigene Validierung (400), Rollen, OpenAPI |
| `DocumentsDisabledTest` | 3 | Crystallon nicht verfügbar: 404 mit dem Grund, `"documents": false`, der Rest bleibt unberührt |
| `InvoiceMappingTest` / `DocumentErrorsTest` | 3 + 7 | Ihre Rechnung → die Nutzdaten der Vorlage (Beträge, Standardwerte, sicherer Dateiname); jeder Crystallon-Fehler → ein Status |
| `DocumentsReflectionTest` | 1 | Schutz für Native: jeder Record der generierten Daten ist für die Reflection registriert |
| `CrystallonTemplateFileTest` | 1 | die Crystallon-Vorlage des Repositorys (`crystallon/templates/gluonify-invoice.json`): gültiges JSON, der genaue Name, den der generierte Code aufruft, dieselben Felder der obersten Ebene wie die generierten Daten (den Fingerabdruck `SCHEMA_SHA256` berechnet nur Crystallon) |
| `DeploySpecsTest` | 3 | die Spezifikationen in `deploy/` verwenden die aktuellen Namen (`uses`, `SOURCE_STORE`), nennen eine Organisation und überschreiben keinen injizierten OIDC-Wert; `deploy/domain.json` begrenzt die Rate und verlangt kein Token; `gluonify.json` (vom Builder gelesen) deklariert nur, was das SDK nicht erkennt (`charm`, `gdown`), und ergibt mit dem abgeleiteten `crystallon` (Markierung im Classpath) dasselbe `uses` wie `deploy/appspec.json` |
| `UsageContractTest` | 8 | `GET /q/usage` (`gluonify-usage/1`): die fünf gemeinsamen Prüfungen des SDK (Form, 401 ohne Token, 403 ohne die Rolle, kein Geheimnis, no-store), dann die Produktrolle `gluonify:source:usage:read`, die gemeinsame Rolle `gluonify:usage:read`, `attribution: none` |

Ein API-Test wird von `NotesResourceTest` kopiert; ein Speichertest von `FileNoteStoreTest` (ohne Quarkus zu starten: schnell).

## 11. Bekannte Stolperfallen

- **Nativ**: Erzeugen Sie **keinen** `HttpClient`, kein `Random` und kein `SecureRandom` in einem `static`-Feld (der Zustand würde zur Kompilierzeit eingefroren, nicht zur Laufzeit): Erzeugen Sie sie bei der ersten Verwendung (siehe `GraphNoteStore.client()`). Lesen Sie das JSON von Dritten als Baum (`JsonNode`) statt in Klassen; ein von Jackson außerhalb einer REST-Signatur (de)serialisierter Typ muss `@RegisterForReflection` tragen. **Ein Fehler, der nur nativ auftritt, ist in `mvn test` nicht zu sehen**: Starten Sie die native ausführbare Datei vor der Auslieferung.
- **Jackson 3**: Das Paket heißt `tools.jackson.databind`, nicht `com.fasterxml.jackson.databind`.
- **Keine Adresse, kein Port, kein Passwort fest im Code**: Alles kommt aus der Umgebung.
- **Verteilte Dateien**: siehe die Regeln in [§7](#verteilte-dateien-sourcestorefiles) (niemals neu schreiben, ~3 s Verzögerung).
- **Webhooks**: schnell mit 2XX antworten, nur Verarbeitetes bestätigen, idempotent sein (ein Ereignis kann zweimal verarbeitet werden), mit einem Schlüssel schützen.
- **Generierter Code**: Die Dateien in `documents/generated/` stammen aus dem Tab *Code* von Crystallon: neu generieren, niemals von Hand ändern; und jeden Record eines generierten Payloads in `DocumentsReflection` eintragen (ein Fehler, der nur in Native auftritt).
- **Eine Entwicklungsidentität hat in der Produktion nichts verloren**: Behalten Sie `@IfBuildProfile("dev")`.
- **Quinoa und die API-Adressen**: Tragen Sie jedes neue API-Präfix in `quarkus.quinoa.ignored-path-prefixes` ein.
- **Unter x86_64-Emulation** (Docker auf Apple Silicon): Bauen Sie mit `--build-arg MAVEN_OPTS=-Djdk.lang.Process.launchMechanism=VFORK`.

## 12. Fehlerbehebung

| Symptom | Wahrscheinliche Ursache |
|---|---|
| 401 in der Produktion | kein Token, abgelaufenes Token oder **Audience** abweichend von `GLUONIFY_SOURCE_OIDC_AUDIENCE`; oder `GLUONIFY_SOURCE_OIDC_ISSUER` stimmt nicht mit dem `iss` des Tokens überein; oder die öffentliche Adresse von Charm hat sich geändert und die Anwendung wurde nicht neu gestartet |
| 500 bei jedem Aufruf mit Token, Log `OIDC Server is not available` nach `PKIX path building failed` | Charm wird über das interne TLS ausgeliefert und die Anwendung vertraut der Wurzel des Clusters nicht: SDK älter als 0.7.5 (`gluonify.sdk.version`: `gluonify-plasma-quarkus-tls` fehlt im Classpath) oder kein `GLUONIFY_CA_FILE` in der Instanz (§6) |
| `/q/health/ready` antwortet 503 mit `notes storage` DOWN, obwohl Gdown läuft und `GLUONIFY_SERVICE_GDOWN_URL` mit `https://` beginnt | Gdown liefert seine HTTP-API über das interne TLS aus und der Client vertraut der Wurzel des Clusters nicht: jeden `HttpClient`, der einen Plattformdienst aufruft, mit `GluonifyTls.httpClient(...)` des SDK bauen (Systemwurzeln plus `GLUONIFY_CA_FILE`), wie `GraphNoteStore` und `PlatformResource`, nie mit einem einfachen `HttpClient.newBuilder()` |
| 403 | gültiges Token, aber ohne die Rolle (`source:read` / `source:write`) |
| Keine Schaltfläche *Anmelden*, die Seite nennt `GLUONIFY_SOURCE_OIDC_CLIENT_ID` | die Client-ID fehlt, oder die öffentliche Adresse von Charm ist unbekannt (`GLUONIFY_SOURCE_OIDC_ISSUER` und `GLUONIFY_OIDC_ISSUER` nicht gesetzt, und kein `GLUONIFY_SOURCE_CHARM_PUBLIC_URL`) |
| Charm lehnt die Anmeldung ab (`redirect_uri`, `invalid_target`) | die Weiterleitung des Clients ist nicht genau die Adresse der Oberfläche (abschließender Schrägstrich inbegriffen), oder seine Audiences enthalten die der Anwendung nicht: `gluonify-<name>` auf der Plattform, `gluonify-source` außerhalb |
| Angemeldet, aber 403 bei den Notizen | dem Konto fehlt `source:read` / `source:write` (Rollen in Charm vergeben, dann ab- und wieder anmelden: die Rollen werden bei der Anmeldung gelesen) |
| Die Anwendung erhält keinen Verkehr | `/q/health/ready` antwortet nicht mit 200 (Speicher nicht erreichbar?): `GET /apps/<name>` zeigt die bereiten Instanzen |
| `store=gdown`: »source.graph.url is empty« | die Anwendung ist nicht mit `"uses": ["gdown"]` deployt |
| Gdown: 401 oder »Unsupported property value type« | falsches Konto; oder eine als Eigenschaft gespeicherte **Map** (siehe §7) |
| Eine angelegte Notiz erscheint nicht sofort (Dateien) | Listen-Cache von ~3 s zwischen Replikaten: aktualisieren |
| Der Build des Repositorys wird abgelehnt | eine Regel `R-…`: die Meldung nennt sie; `mvn test` (`ConformityTest`) zeigt sie bei Ihnen |
| `mvn package` findet Node nicht | Netzwerkzugriff zum Herunterladen, oder `-Dquarkus.quinoa=false`, um ohne Oberfläche zu bauen |
| Die native Anwendung stürzt beim Start ab, in der JVM aber nicht | ein zur Kompilierzeit eingefrorener Zustand (`static`) oder fehlende Reflexion (§11) |
| `POST /api/documents/invoice`: 404 „documents are off“ | Crystallon ist nicht verfügbar: Die Anwendung ist nicht mit `"uses": ["crystallon"]` deployt (durch den Builder: SDK älter als 0.7.1 oder Ableitung abgeschaltet) oder auf Ihrem Rechner fehlt `gluonify login <Zone>` |
| Dokumente: 502 „did not accept the token of the application“ | Die Anwendung ist nicht mit `"uses": ["crystallon"]` deployt, die Plattform stellt noch keine Anwendungs-Token aus, oder die Token-Datei fehlt, ist leer oder veraltet; auf Ihrem Rechner führen Sie `gluonify login <Zone>` erneut aus |
| Dokumente: 502 „does not know the template“ | keine Vorlage namens `Gluonify invoice` in der Organisation des Tokens (Token der Anwendung: die Organisation der Anwendung oder die Standardorganisation von Crystallon): Lesen Sie `templates` im Build des Builders (`GET /v1/builds/<id>`: `failed` mit Grund; fehlt, wenn die Anwendung Crystallon nicht nutzt oder die Datei fehlt); ohne den Builder importieren Sie `crystallon/templates/gluonify-invoice.json` in der Konsole von Crystallon |
| Builder: Vorlage `Gluonify invoice` als `differs` gemeldet | die Vorlage in Crystallon erwartet andere Daten als die Datei: nichts wurde geschrieben; ändern Sie sie in der Konsole (oder löschen Sie sie), exportieren Sie sie, generieren Sie den Code neu und committen Sie beides |
| Dokumente: 422 mit `code` und `path` | die Vorlage kann diese Daten nicht rendern: `path` ist die Stelle des Problems in der Vorlage |
| Die Dokumente funktionieren auf der JVM, scheitern aber beim ersten Aufruf in der nativen Datei | ein Record der generierten Daten fehlt in `DocumentsReflection` |

---

*Gluonify ist eine minimalistische Plattform für native Quarkus-Anwendungen: [gluonify.cloud](https://gluonify.cloud) (Vorstellung) und [gluonify.io](https://gluonify.io) (Technik). Dieses Repository ist bewusst klein: Es lässt sich in einer Stunde lesen.*

## Lizenz

Copyright (c) 2026 Gluonify.

Dieses Repository wird unter der [Apache-Lizenz, Version 2.0](LICENSE) veröffentlicht. Sie dürfen es zu den
Bedingungen dieser Lizenz nutzen, verändern und weitergeben, auch kommerziell; es wird „wie besehen“ und ohne
Gewährleistung bereitgestellt. Komponenten Dritter bleiben unter ihren eigenen Lizenzen (siehe `NOTICE`,
falls vorhanden).
