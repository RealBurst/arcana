/*
 * Copyright 2026 Stephane Bury
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package be.stef.arcana.explorer;

import java.util.ListResourceBundle;

/**
 * Texts of the Windows Explorer menu and windows in German (see {@link Texts}).
 *
 * @author Stef
 * @since 1.3.0
 */
public class Texts_de extends ListResourceBundle {

    @Override
    protected Object[][] getContents() {
        return new Object[][] {
            {"menu.root", "Arcana"},
            {"menu.extractHere", "Hier entpacken"},
            {"menu.extractTo", "In einen Ordner mit dem Namen des Archivs entpacken"},
            {"menu.add", "Zum Archiv hinzuf\u00fcgen..."},
            {"menu.list", "Inhalt anzeigen"},
            {"menu.info", "Informationen"},
            {"button.ok", "OK"},
            {"button.cancel", "Abbrechen"},
            {"button.close", "Schlie\u00dfen"},
            {"button.copy", "Kopieren"},
            {"button.browse", "Durchsuchen..."},
            {"button.compress", "Komprimieren"},
            {"button.defaults", "Standardwerte"},
            {"button.replace", "Ersetzen"},
            {"button.skip", "\u00dcberspringen"},
            {"button.replaceAll", "Alle ersetzen"},
            {"button.skipAll", "Alle \u00fcberspringen"},
            {"button.merge", "Zusammenf\u00fchren"},
            {"button.extractHereAnyway", "Trotzdem hier entpacken"},
            {"add.title", "Zum Archiv hinzuf\u00fcgen"},
            {"add.archive", "Archiv:"},
            {"add.format", "Format:"},
            {"add.options", "Optionen"},
            {"add.sources.one", "Quelle: {0}"},
            {"add.sources.many", "{0} Elemente aus {1}"},
            {"add.noOptions", "Keine Optionen f\u00fcr dieses Format."},
            {"add.level", "Stufe:"},
            {"add.default", "{0} (Standard)"},
            {"add.fast", "{0} (schnell)"},
            {"add.password", "Passwort:"},
            {"add.confirm", "Best\u00e4tigen:"},
            {"add.passwordNote", "Leer lassen f\u00fcr keine Verschl\u00fcsselung. AES-256."},
            {"add.passwordMismatch", "Die beiden Passw\u00f6rter stimmen nicht \u00fcberein."},
            {"add.threads", "Threads:"},
            {"add.threadsAuto", "Einer pro Prozessor ({0})"},
            {"add.long", "Suche \u00fcber gro\u00dfe Distanz (Fenster von 128 MiB)"},
            {"add.longNote", "F\u00fcr gro\u00dfe Dateien mit weit entfernten Wiederholungen; das Entpacken braucht dann 128 MiB."},
            {"add.method", "Methode:"},
            {"add.singleFile", "(eine Datei)"},
            {"add.singleFileOnly", "Dieses Format enth\u00e4lt nur eine Datei: w\u00e4hlen Sie ein tar-Format f\u00fcr mehrere Dateien oder einen Ordner."},
            {"add.emptyName", "Geben Sie den Namen des Archivs an."},
            {"add.insideSource", "Das Archiv darf nicht in einem zu komprimierenden Ordner liegen."},
            {"add.noFolder", "Der Ordner \"{0}\" existiert nicht."},
            {"add.exists", "Die Datei \"{0}\" existiert bereits. Ersetzen?"},
            {"add.chooseTitle", "Zu erstellendes Archiv"},
            {"progress.compressing", "Komprimieren nach {0}"},
            {"progress.extracting", "{0} wird entpackt"},
            {"progress.reading", "{0} wird gelesen"},
            {"progress.written", "{0} geschrieben"},
            {"progress.sources", "Quellen: {0}"},
            {"progress.extracted", "{0} in {1} Dateien"},
            {"progress.elapsed", "Dauer: {0}"},
            {"progress.cancelling", "Wird abgebrochen..."},
            {"extract.title", "Entpacken"},
            {"extract.exists", "Der Ordner \"{0}\" existiert bereits."},
            {"extract.newFolder", "\"{0}\" erstellen"},
            {"extract.manyRoots", "Das Archiv enth\u00e4lt {0} Elemente in der obersten Ebene."},
            {"extract.subfolder", "Ordner \"{0}\" erstellen"},
            {"extract.empty", "Das Archiv \"{0}\" ist leer: nichts entpackt."},
            {"extract.conflict", "Die Datei \"{0}\" existiert bereits im Ziel.\n\nVorhanden: {1}, {2}\nAus dem Archiv: {3}, {4}\n\nErsetzen?"},
            {"extract.conflictTitle", "Datei existiert bereits"},
            {"extract.failures", "Einige Dateien konnten nicht verschoben werden:\n{0}"},
            {"password.title", "Passwort"},
            {"password.ask", "Das Archiv \"{0}\" ist verschl\u00fcsselt. Passwort:"},
            {"password.wrong", "Falsches Passwort f\u00fcr \"{0}\". Erneut versuchen:"},
            {"error.title", "Arcana - Fehler"},
            {"error.message", "Fehler: {0}"},
            {"list.title", "{0} - Inhalt"},
            {"list.name", "Name"},
            {"list.size", "Gr\u00f6\u00dfe"},
            {"list.packed", "Gepackt"},
            {"list.modified", "Ge\u00e4ndert"},
            {"list.method", "Methode"},
            {"list.total", "{0} Eintr\u00e4ge, {1}"},
            {"list.empty", "Das Archiv ist leer."},
            {"info.title", "{0} - Informationen"},
            {"info.file", "Datei"},
            {"info.category", "Kategorie"},
            {"info.type", "Typ"},
            {"info.description", "Beschreibung"},
            {"info.confidence", "Zuverl\u00e4ssigkeit"},
            {"install.title", "Arcana - Explorer-Men\u00fc"},
            {"install.done", "Das Arcana-Men\u00fc wurde f\u00fcr Dateien und Ordner hinzugef\u00fcgt (aktueller Benutzer).\nEs ersetzt vorhandene alte Arcana-Eintr\u00e4ge."},
            {"install.win11", "Unter Windows 11 befindet es sich unter \"Weitere Optionen anzeigen\" (Umschalt+F10)."},
            {"install.severalJars", "Achtung: mehrere Arcana-JARs in {0}. Behalten Sie nur eines."},
            {"install.failed", "Das Men\u00fc konnte nicht installiert werden: {0}"},
            {"install.java", "Vom Men\u00fc verwendetes Java: {0}"},
            {"update.done", "Das Arcana-Men\u00fc wurde aktualisiert (aktueller Benutzer)."},
            {"splash.starting", "Wird gestartet..."},
            {"uninstall.done", "Das Arcana-Men\u00fc wurde entfernt."},
        };
    }
}
