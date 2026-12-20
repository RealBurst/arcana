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
 * Texts of the Windows Explorer menu and windows in Dutch (see {@link Texts}).
 *
 * @author Stef
 * @since 1.3.0
 */
public class Texts_nl extends ListResourceBundle {

    @Override
    protected Object[][] getContents() {
        return new Object[][] {
            {"menu.root", "Arcana"},
            {"menu.extractHere", "Hier uitpakken"},
            {"menu.extractTo", "Uitpakken naar een map met de naam van het archief"},
            {"menu.add", "Toevoegen aan archief..."},
            {"menu.list", "Inhoud weergeven"},
            {"menu.info", "Informatie"},
            {"button.ok", "OK"},
            {"button.cancel", "Annuleren"},
            {"button.close", "Sluiten"},
            {"button.copy", "Kopi\u00ebren"},
            {"button.browse", "Bladeren..."},
            {"button.compress", "Comprimeren"},
            {"button.defaults", "Standaardwaarden"},
            {"button.replace", "Vervangen"},
            {"button.skip", "Overslaan"},
            {"button.replaceAll", "Alles vervangen"},
            {"button.skipAll", "Alles overslaan"},
            {"button.merge", "Samenvoegen"},
            {"button.extractHereAnyway", "Toch hier uitpakken"},
            {"add.title", "Toevoegen aan archief"},
            {"add.archive", "Archief:"},
            {"add.format", "Formaat:"},
            {"add.options", "Opties"},
            {"add.sources.one", "Bron: {0}"},
            {"add.sources.many", "{0} items uit {1}"},
            {"add.noOptions", "Geen opties voor dit formaat."},
            {"add.level", "Niveau:"},
            {"add.default", "{0} (standaard)"},
            {"add.fast", "{0} (snel)"},
            {"add.password", "Wachtwoord:"},
            {"add.confirm", "Bevestigen:"},
            {"add.passwordNote", "Leeg laten voor geen versleuteling. AES-256."},
            {"add.passwordMismatch", "De twee wachtwoorden verschillen."},
            {"add.threads", "Threads:"},
            {"add.threadsAuto", "E\u00e9n per processor ({0})"},
            {"add.long", "Zoeken op lange afstand (venster van 128 MiB)"},
            {"add.longNote", "Voor grote bestanden met verre herhalingen; uitpakken vraagt dan 128 MiB."},
            {"add.method", "Methode:"},
            {"add.singleFile", "(\u00e9\u00e9n bestand)"},
            {"add.singleFileOnly", "Dit formaat bevat \u00e9\u00e9n bestand: kies een tar-formaat voor meerdere bestanden of een map."},
            {"add.emptyName", "Geef de naam van het archief op."},
            {"add.insideSource", "Het archief mag niet in een map staan die gecomprimeerd wordt."},
            {"add.noFolder", "De map \"{0}\" bestaat niet."},
            {"add.exists", "Het bestand \"{0}\" bestaat al. Vervangen?"},
            {"add.chooseTitle", "Te maken archief"},
            {"progress.compressing", "Comprimeren naar {0}"},
            {"progress.extracting", "{0} uitpakken"},
            {"progress.reading", "{0} lezen"},
            {"progress.written", "{0} geschreven"},
            {"progress.sources", "bronnen: {0}"},
            {"progress.extracted", "{0} in {1} bestanden"},
            {"progress.elapsed", "verstreken: {0}"},
            {"progress.cancelling", "Annuleren..."},
            {"extract.title", "Uitpakken"},
            {"extract.exists", "De map \"{0}\" bestaat al."},
            {"extract.newFolder", "\"{0}\" maken"},
            {"extract.manyRoots", "Het archief bevat {0} items in de hoofdmap."},
            {"extract.subfolder", "De map \"{0}\" maken"},
            {"extract.empty", "Het archief \"{0}\" is leeg: niets uitgepakt."},
            {"extract.conflict", "Het bestand \"{0}\" bestaat al in de doelmap.\n\nBestaand: {1}, {2}\nUit het archief: {3}, {4}\n\nVervangen?"},
            {"extract.conflictTitle", "Bestand bestaat al"},
            {"extract.failures", "Sommige bestanden konden niet worden geplaatst:\n{0}"},
            {"password.title", "Wachtwoord"},
            {"password.ask", "Het archief \"{0}\" is versleuteld. Wachtwoord:"},
            {"password.wrong", "Onjuist wachtwoord voor \"{0}\". Probeer opnieuw:"},
            {"error.title", "Arcana - fout"},
            {"error.message", "Fout: {0}"},
            {"list.title", "{0} - inhoud"},
            {"list.name", "Naam"},
            {"list.size", "Grootte"},
            {"list.packed", "Gecomprimeerd"},
            {"list.modified", "Gewijzigd"},
            {"list.method", "Methode"},
            {"list.total", "{0} items, {1}"},
            {"list.empty", "Het archief is leeg."},
            {"info.title", "{0} - informatie"},
            {"info.file", "Bestand"},
            {"info.category", "Categorie"},
            {"info.type", "Type"},
            {"info.description", "Beschrijving"},
            {"info.confidence", "Betrouwbaarheid"},
            {"install.title", "Arcana - Verkenner-menu"},
            {"install.done", "Het Arcana-menu is toegevoegd voor bestanden en mappen (huidige gebruiker).\nHet vervangt eventuele oude Arcana-items."},
            {"install.win11", "In Windows 11 staat het onder \"Meer opties weergeven\" (Shift+F10)."},
            {"install.severalJars", "Let op: meerdere Arcana-jars in {0}. Bewaar er maar \u00e9\u00e9n."},
            {"install.failed", "Het menu kon niet worden ge\u00efnstalleerd: {0}"},
            {"install.java", "Java gebruikt door het menu: {0}"},
            {"update.done", "Het Arcana-menu is bijgewerkt (huidige gebruiker)."},
            {"splash.starting", "Bezig met starten..."},
            {"uninstall.done", "Het Arcana-menu is verwijderd."},
        };
    }
}
