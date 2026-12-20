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
 * Texts of the Windows Explorer menu and windows in French (see {@link Texts}).
 *
 * @author Stef
 * @since 1.3.0
 */
public class Texts_fr extends ListResourceBundle {

    @Override
    protected Object[][] getContents() {
        return new Object[][] {
            {"menu.root", "Arcana"},
            {"menu.extractHere", "Extraire ici"},
            {"menu.extractTo", "Extraire dans un dossier au nom de l'archive"},
            {"menu.add", "Ajouter \u00e0 une archive..."},
            {"menu.list", "Lister le contenu"},
            {"menu.info", "Informations"},
            {"button.ok", "OK"},
            {"button.cancel", "Annuler"},
            {"button.close", "Fermer"},
            {"button.copy", "Copier"},
            {"button.browse", "Parcourir..."},
            {"button.compress", "Compresser"},
            {"button.defaults", "Valeurs par d\u00e9faut"},
            {"button.replace", "Remplacer"},
            {"button.skip", "Ignorer"},
            {"button.replaceAll", "Remplacer tout"},
            {"button.skipAll", "Ignorer tout"},
            {"button.merge", "Fusionner"},
            {"button.extractHereAnyway", "Extraire ici quand m\u00eame"},
            {"add.title", "Ajouter \u00e0 une archive"},
            {"add.archive", "Archive :"},
            {"add.format", "Format :"},
            {"add.options", "Options"},
            {"add.sources.one", "Source : {0}"},
            {"add.sources.many", "{0} \u00e9l\u00e9ments de {1}"},
            {"add.noOptions", "Aucune option pour ce format."},
            {"add.level", "Niveau :"},
            {"add.default", "{0} (par d\u00e9faut)"},
            {"add.fast", "{0} (rapide)"},
            {"add.password", "Mot de passe :"},
            {"add.confirm", "Confirmation :"},
            {"add.passwordNote", "Laisser vide pour ne pas chiffrer. AES-256."},
            {"add.passwordMismatch", "Les deux mots de passe sont diff\u00e9rents."},
            {"add.threads", "Threads :"},
            {"add.threadsAuto", "Un par processeur ({0})"},
            {"add.long", "Recherche longue distance (fen\u00eatre de 128 Mio)"},
            {"add.longNote", "Pour les gros fichiers aux r\u00e9p\u00e9titions \u00e9loign\u00e9es ; la d\u00e9compression demande alors 128 Mio."},
            {"add.method", "M\u00e9thode :"},
            {"add.singleFile", "(un seul fichier)"},
            {"add.singleFileOnly", "Ce format ne contient qu'un seul fichier : choisissez un format tar pour plusieurs fichiers ou un dossier."},
            {"add.emptyName", "Indiquez le nom de l'archive."},
            {"add.insideSource", "L'archive ne peut pas se trouver dans un dossier \u00e0 compresser."},
            {"add.noFolder", "Le dossier \u00ab {0} \u00bb n'existe pas."},
            {"add.exists", "Le fichier \u00ab {0} \u00bb existe d\u00e9j\u00e0. Le remplacer ?"},
            {"add.chooseTitle", "Archive \u00e0 cr\u00e9er"},
            {"progress.compressing", "Compression dans {0}"},
            {"progress.extracting", "Extraction de {0}"},
            {"progress.reading", "Lecture de {0}"},
            {"progress.written", "{0} \u00e9crits"},
            {"progress.sources", "sources : {0}"},
            {"progress.extracted", "{0} dans {1} fichiers"},
            {"progress.elapsed", "dur\u00e9e : {0}"},
            {"progress.cancelling", "Annulation..."},
            {"extract.title", "Extraction"},
            {"extract.exists", "Le dossier \u00ab {0} \u00bb existe d\u00e9j\u00e0."},
            {"extract.newFolder", "Cr\u00e9er \u00ab {0} \u00bb"},
            {"extract.manyRoots", "L'archive contient {0} \u00e9l\u00e9ments \u00e0 sa racine."},
            {"extract.subfolder", "Cr\u00e9er le dossier \u00ab {0} \u00bb"},
            {"extract.empty", "L'archive \u00ab {0} \u00bb est vide : rien n'a \u00e9t\u00e9 extrait."},
            {"extract.conflict", "Le fichier \u00ab {0} \u00bb existe d\u00e9j\u00e0 dans la destination.\n\nExistant : {1}, {2}\nDe l'archive : {3}, {4}\n\nLe remplacer ?"},
            {"extract.conflictTitle", "Le fichier existe d\u00e9j\u00e0"},
            {"extract.failures", "Certains fichiers n'ont pas pu \u00eatre mis en place :\n{0}"},
            {"password.title", "Mot de passe"},
            {"password.ask", "L'archive \u00ab {0} \u00bb est chiffr\u00e9e. Mot de passe :"},
            {"password.wrong", "Mot de passe incorrect pour \u00ab {0} \u00bb. R\u00e9essayez :"},
            {"error.title", "Arcana - erreur"},
            {"error.message", "Erreur : {0}"},
            {"list.title", "{0} - contenu"},
            {"list.name", "Nom"},
            {"list.size", "Taille"},
            {"list.packed", "Compress\u00e9"},
            {"list.modified", "Modifi\u00e9"},
            {"list.method", "M\u00e9thode"},
            {"list.total", "{0} \u00e9l\u00e9ments, {1}"},
            {"list.empty", "L'archive est vide."},
            {"info.title", "{0} - informations"},
            {"info.file", "Fichier"},
            {"info.category", "Cat\u00e9gorie"},
            {"info.type", "Type"},
            {"info.description", "Description"},
            {"info.confidence", "Fiabilit\u00e9"},
            {"install.title", "Arcana - menu de l'Explorateur"},
            {"install.done", "Le menu Arcana a \u00e9t\u00e9 ajout\u00e9 pour les fichiers et les dossiers (utilisateur actuel).\nIl remplace les anciennes entr\u00e9es Arcana s'il y en avait."},
            {"install.win11", "Sous Windows 11, il se trouve dans \u00ab Afficher plus d'options \u00bb (Maj+F10)."},
            {"install.severalJars", "Attention : plusieurs JAR Arcana dans {0}. N'en gardez qu'un."},
            {"install.failed", "Le menu n'a pas pu \u00eatre install\u00e9 : {0}"},
            {"install.java", "Java utilis\u00e9 par le menu : {0}"},
            {"update.done", "Le menu Arcana a \u00e9t\u00e9 mis \u00e0 jour (utilisateur actuel)."},
            {"splash.starting", "D\u00e9marrage..."},
            {"uninstall.done", "Le menu Arcana a \u00e9t\u00e9 retir\u00e9."},
        };
    }
}
