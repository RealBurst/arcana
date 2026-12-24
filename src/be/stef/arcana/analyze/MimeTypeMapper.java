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
package be.stef.arcana.analyze;

import be.stef.arcana.Arcana;

import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Maps {@link Identification} types returned by {@link Arcana#identify(java.io.File)} to MIME types.
 *
 * @author gorbs
 * */
public final class MimeTypeMapper {

    /** Generic MIME fallback for an unrecognized type. */
    private static final String BINARY = "application/octet-stream";
    /** Generic MIME fallback for plugin-defined archive types. */
    private static final String ARCHIVE = "application/x-archive";
    private static final Map<String, String> MIME_TYPES;

    static {
        final Map<String, String> types = new HashMap<>();

        add(types, "ZIP", "application/zip");
        add(types, "APK", "application/vnd.android.package-archive");
        add(types, "EPUB", "application/epub+zip");
        add(types, "DOCX", "application/vnd.openxmlformats-officedocument.wordprocessingml.document");
        add(types, "XLSX", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        add(types, "PPTX", "application/vnd.openxmlformats-officedocument.presentationml.presentation");
        add(types, "OOXML", "application/zip");
        add(types, "JAR", "application/java-archive");
        add(types, "RAR", "application/vnd.rar");
        add(types, "7-Zip", "application/x-7z-compressed");
        add(types, "GZIP", "application/gzip");
        add(types, "XZ", "application/x-xz");
        add(types, "bzip2", "application/x-bzip2");
        add(types, "Zstandard", "application/zstd");
        add(types, "LZ4", "application/x-lz4");
        add(types, "lzip", "application/x-lzip");
        add(types, "lzop", "application/x-lzop");
        add(types, "Cabinet", "application/vnd.ms-cab-compressed");
        add(types, "compress", "application/x-compress");
        add(types, "TAR", "application/x-tar");
        add(types, "DEB", "application/vnd.debian.binary-package");
        add(types, "AR", ARCHIVE);
        add(types, "LHA", "application/x-lzh-compressed");
        add(types, "DMG", "application/x-apple-diskimage");

        add(types, "BZIP2", "application/x-bzip2");
        add(types, "TAR+GZIP", "application/x-compressed-tar");
        add(types, "TAR+BZIP2", "application/x-bzip-compressed-tar");
        add(types, "TAR+XZ", "application/x-xz-compressed-tar");
        add(types, "TAR+LZ4", "application/x-lz4-compressed-tar");
        add(types, "TAR+Zstandard", "application/x-zstd-compressed-tar");
        add(types, "Snappy", "application/x-snappy-framed");
        add(types, "CPIO", "application/x-cpio");
        add(types, "LZMA", "application/x-lzma");
        add(types, "Unix compress", "application/x-compress");
        add(types, "RPM", "application/x-rpm");
        add(types, "XAR", "application/x-xar");
        add(types, "ISO 9660", "application/x-iso9660-image");
        add(types, "UDF", "application/x-udf");
        add(types, "WIM", "application/x-ms-wim");
        add(types, "SquashFS", "application/x-squashfs");
        add(types, "Amiga disk image", "application/x-amiga-disk-format");
        add(types, "Apple disk image", "application/x-apple-diskimage");
        add(types, "OLE compound file", "application/x-ole-storage");
        add(types, "CHM", "application/vnd.ms-htmlhelp");
        add(types, "ARJ", "application/x-arj");
        add(types, "MS compress (SZDD)", "application/x-ms-compress-szdd");
        add(types, "LHA/LZH", "application/x-lzh-compressed");
        add(types, "Brotli", "application/x-brotli");
        add(types, "TAR+Brotli", "application/x-brotli-compressed-tar");
        add(types, "TAR+lzip", "application/x-lzip-compressed-tar");
        add(types, "TAR+lzop", "application/x-lzop-compressed-tar");

        add(types, "SQLite", "application/vnd.sqlite3");
        add(types, "Access", "application/x-msaccess");
        add(types, "Registry", "application/x-windows-registry-hive");
        add(types, "text (UTF-8)", "text/plain");
        add(types, "text (UTF-16 LE)", "text/plain");
        add(types, "text (UTF-16 BE)", "text/plain");
        add(types, "OOXML (encrypted)", "application/vnd.ms-office");
        add(types, "OLE2", "application/x-ole-storage");
        add(types, "DOC", "application/msword");
        add(types, "XLS", "application/vnd.ms-excel");
        add(types, "PPT", "application/vnd.ms-powerpoint");
        add(types, "MSI", "application/x-msi");
        add(types, "MSG", "application/vnd.ms-outlook");

        add(types, "MS-DOS", "application/x-msdos-program");
        add(types, "PE32", "application/vnd.microsoft.portable-executable");
        add(types, "PE32+", "application/vnd.microsoft.portable-executable");
        add(types, "ELF", "application/x-elf");
        add(types, "Mach-O", "application/x-mach-binary");
        add(types, "Java class", "application/java-vm");
        add(types, "WebAssembly", "application/wasm");

        add(types, "PNG", "image/png");
        add(types, "JPEG", "image/jpeg");
        add(types, "GIF", "image/gif");
        add(types, "BMP", "image/bmp");
        add(types, "TIFF", "image/tiff");
        add(types, "PDF", "application/pdf");
        add(types, "RIFF", BINARY);
        add(types, "Ogg", "audio/ogg");
        add(types, "FLAC", "audio/flac");
        add(types, "MP3", "audio/mpeg");
        add(types, "OpenType/TrueType", "application/font-sfnt");
        add(types, "WOFF2", "font/woff2");
        add(types, "WOFF", "font/woff");
        add(types, "WAV", "audio/wav");
        add(types, "AVI", "video/x-msvideo");
        add(types, "WebP", "image/webp");
        add(types, "HEIF/HEIC", "image/heif");
        add(types, "MP4", "video/mp4");
        add(types, "MOV", "video/quicktime");
        add(types, "M4A", "audio/mp4");

        add(types, "unknown", BINARY);

        MIME_TYPES = Collections.unmodifiableMap(types);
    }

    /** Returns the MIME type for an identification, using a generic type when no specific mapping exists. */
    public String getMimeType(final Identification identification) {
        if (identification == null) return BINARY;
        if (identification.type != null) {
            final String mimeType = MIME_TYPES.get(normalize(identification.type));
            if (mimeType != null) return mimeType;
        }
        // Plugin analyzers may return types not known to this fixed table.
        return "archive".equalsIgnoreCase(identification.category) ? ARCHIVE : BINARY;
    }

    private static void add(final Map<String, String> types, final String type, final String mimeType) {
        types.put(normalize(type), mimeType);
    }

    private static String normalize(final String type) {
        return type.trim().toLowerCase(Locale.ROOT);
    }
}