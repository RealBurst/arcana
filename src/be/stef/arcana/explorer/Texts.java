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
 * Texts of the Windows Explorer menu and windows, in English: the
 * default, used when Windows is in a language without its own class.
 * <p>
 * Another language: copy this class as {@code Texts_xx} (xx: ISO 639
 * language code, as {@code Texts_fr}) and translate the values; characters
 * outside ASCII are written as \\uXXXX. Nothing else to change: Java picks
 * the class of the Windows display language.
 *
 * @author Stef
 * @since 1.3.0
 */
public class Texts extends ListResourceBundle {

    @Override
    protected Object[][] getContents() {
        return new Object[][] {
            {"menu.root", "Arcana"},
            {"menu.extractHere", "Extract here"},
            {"menu.extractTo", "Extract to a folder named after the archive"},
            {"menu.add", "Add to archive..."},
            {"menu.list", "List content"},
            {"menu.info", "Information"},
            {"button.ok", "OK"},
            {"button.cancel", "Cancel"},
            {"button.close", "Close"},
            {"button.copy", "Copy"},
            {"button.browse", "Browse..."},
            {"button.compress", "Compress"},
            {"button.defaults", "Default values"},
            {"button.replace", "Replace"},
            {"button.skip", "Skip"},
            {"button.replaceAll", "Replace all"},
            {"button.skipAll", "Skip all"},
            {"button.merge", "Merge"},
            {"button.extractHereAnyway", "Extract here anyway"},
            {"add.title", "Add to archive"},
            {"add.archive", "Archive:"},
            {"add.format", "Format:"},
            {"add.options", "Options"},
            {"add.sources.one", "Source: {0}"},
            {"add.sources.many", "{0} items from {1}"},
            {"add.noOptions", "No option for this format."},
            {"add.level", "Level:"},
            {"add.default", "{0} (default)"},
            {"add.fast", "{0} (fast)"},
            {"add.password", "Password:"},
            {"add.confirm", "Confirm:"},
            {"add.passwordNote", "Leave empty for no encryption. AES-256."},
            {"add.passwordMismatch", "The two passwords differ."},
            {"add.threads", "Threads:"},
            {"add.threadsAuto", "One per processor ({0})"},
            {"add.long", "Long distance matching (128 MiB window)"},
            {"add.longNote", "For large files with distant repeats; decompression then needs 128 MiB."},
            {"add.method", "Method:"},
            {"add.singleFile", "(single file)"},
            {"add.singleFileOnly", "This format holds a single file: choose a tar format for several files or a folder."},
            {"add.emptyName", "Give the name of the archive."},
            {"add.insideSource", "The archive cannot be inside a folder being compressed."},
            {"add.noFolder", "The folder \"{0}\" does not exist."},
            {"add.exists", "The file \"{0}\" already exists. Replace it?"},
            {"add.chooseTitle", "Archive to create"},
            {"progress.compressing", "Compressing into {0}"},
            {"progress.extracting", "Extracting {0}"},
            {"progress.reading", "Reading {0}"},
            {"progress.written", "{0} written"},
            {"progress.sources", "sources: {0}"},
            {"progress.extracted", "{0} in {1} files"},
            {"progress.elapsed", "elapsed: {0}"},
            {"progress.cancelling", "Cancelling..."},
            {"extract.title", "Extract"},
            {"extract.exists", "The folder \"{0}\" already exists."},
            {"extract.newFolder", "Create \"{0}\""},
            {"extract.manyRoots", "The archive contains {0} items at its root."},
            {"extract.subfolder", "Create the folder \"{0}\""},
            {"extract.empty", "The archive \"{0}\" is empty: nothing extracted."},
            {"extract.conflict", "The file \"{0}\" already exists in the destination.\n\nExisting: {1}, {2}\nFrom the archive: {3}, {4}\n\nReplace it?"},
            {"extract.conflictTitle", "File already exists"},
            {"extract.failures", "Some files could not be moved into place:\n{0}"},
            {"password.title", "Password"},
            {"password.ask", "The archive \"{0}\" is encrypted. Password:"},
            {"password.wrong", "Wrong password for \"{0}\". Try again:"},
            {"error.title", "Arcana - error"},
            {"error.message", "Error: {0}"},
            {"list.title", "{0} - content"},
            {"list.name", "Name"},
            {"list.size", "Size"},
            {"list.packed", "Packed"},
            {"list.modified", "Modified"},
            {"list.method", "Method"},
            {"list.total", "{0} entries, {1}"},
            {"list.empty", "The archive is empty."},
            {"info.title", "{0} - information"},
            {"info.file", "File"},
            {"info.category", "Category"},
            {"info.type", "Type"},
            {"info.description", "Description"},
            {"info.confidence", "Confidence"},
            {"install.title", "Arcana - Explorer menu"},
            {"install.done", "The Arcana menu was added for files and folders (current user).\nIt replaces the previous Arcana entries, if any."},
            {"install.win11", "On Windows 11, it is under \"Show more options\" (Shift+F10)."},
            {"install.severalJars", "Warning: several Arcana jars in {0}. Keep only one."},
            {"install.failed", "The menu could not be installed: {0}"},
            {"install.java", "Java used by the menu: {0}"},
            {"update.done", "The Arcana menu was updated (current user)."},
            {"splash.starting", "Starting..."},
            {"uninstall.done", "The Arcana menu was removed."},
        };
    }
}
