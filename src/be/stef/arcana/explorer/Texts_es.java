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
 * Texts of the Windows Explorer menu and windows in Spanish (see {@link Texts}).
 *
 * @author Stef
 * @since 1.3.0
 */
public class Texts_es extends ListResourceBundle {

    @Override
    protected Object[][] getContents() {
        return new Object[][] {
            {"menu.root", "Arcana"},
            {"menu.extractHere", "Extraer aqu\u00ed"},
            {"menu.extractTo", "Extraer en una carpeta con el nombre del archivo comprimido"},
            {"menu.add", "A\u00f1adir a un archivo comprimido..."},
            {"menu.list", "Mostrar contenido"},
            {"menu.info", "Informaci\u00f3n"},
            {"button.ok", "Aceptar"},
            {"button.cancel", "Cancelar"},
            {"button.close", "Cerrar"},
            {"button.copy", "Copiar"},
            {"button.browse", "Examinar..."},
            {"button.compress", "Comprimir"},
            {"button.defaults", "Valores predeterminados"},
            {"button.replace", "Reemplazar"},
            {"button.skip", "Omitir"},
            {"button.replaceAll", "Reemplazar todo"},
            {"button.skipAll", "Omitir todo"},
            {"button.merge", "Combinar"},
            {"button.extractHereAnyway", "Extraer aqu\u00ed de todos modos"},
            {"add.title", "A\u00f1adir a un archivo comprimido"},
            {"add.archive", "Archivo comprimido:"},
            {"add.format", "Formato:"},
            {"add.options", "Opciones"},
            {"add.sources.one", "Origen: {0}"},
            {"add.sources.many", "{0} elementos de {1}"},
            {"add.noOptions", "Sin opciones para este formato."},
            {"add.level", "Nivel:"},
            {"add.default", "{0} (predeterminado)"},
            {"add.fast", "{0} (r\u00e1pido)"},
            {"add.password", "Contrase\u00f1a:"},
            {"add.confirm", "Confirmar:"},
            {"add.passwordNote", "Dejar vac\u00edo para no cifrar. AES-256."},
            {"add.passwordMismatch", "Las dos contrase\u00f1as no coinciden."},
            {"add.threads", "Hilos:"},
            {"add.threadsAuto", "Uno por procesador ({0})"},
            {"add.long", "B\u00fasqueda a larga distancia (ventana de 128 MiB)"},
            {"add.longNote", "Para archivos grandes con repeticiones lejanas; la descompresi\u00f3n necesita entonces 128 MiB."},
            {"add.method", "M\u00e9todo:"},
            {"add.singleFile", "(un solo archivo)"},
            {"add.singleFileOnly", "Este formato contiene un solo archivo: elija un formato tar para varios archivos o una carpeta."},
            {"add.emptyName", "Indique el nombre del archivo comprimido."},
            {"add.insideSource", "El archivo comprimido no puede estar dentro de una carpeta que se comprime."},
            {"add.noFolder", "La carpeta \"{0}\" no existe."},
            {"add.exists", "El archivo \"{0}\" ya existe. \u00bfReemplazarlo?"},
            {"add.chooseTitle", "Archivo comprimido que crear"},
            {"progress.compressing", "Comprimiendo en {0}"},
            {"progress.extracting", "Extrayendo {0}"},
            {"progress.reading", "Leyendo {0}"},
            {"progress.written", "{0} escritos"},
            {"progress.sources", "or\u00edgenes: {0}"},
            {"progress.extracted", "{0} en {1} archivos"},
            {"progress.elapsed", "tiempo: {0}"},
            {"progress.cancelling", "Cancelando..."},
            {"extract.title", "Extraer"},
            {"extract.exists", "La carpeta \"{0}\" ya existe."},
            {"extract.newFolder", "Crear \"{0}\""},
            {"extract.manyRoots", "El archivo comprimido contiene {0} elementos en su ra\u00edz."},
            {"extract.subfolder", "Crear la carpeta \"{0}\""},
            {"extract.empty", "El archivo comprimido \"{0}\" est\u00e1 vac\u00edo: no se ha extra\u00eddo nada."},
            {"extract.conflict", "El archivo \"{0}\" ya existe en el destino.\n\nExistente: {1}, {2}\nDel archivo comprimido: {3}, {4}\n\n\u00bfReemplazarlo?"},
            {"extract.conflictTitle", "El archivo ya existe"},
            {"extract.failures", "Algunos archivos no se pudieron colocar:\n{0}"},
            {"password.title", "Contrase\u00f1a"},
            {"password.ask", "El archivo comprimido \"{0}\" est\u00e1 cifrado. Contrase\u00f1a:"},
            {"password.wrong", "Contrase\u00f1a incorrecta para \"{0}\". Int\u00e9ntelo de nuevo:"},
            {"error.title", "Arcana - error"},
            {"error.message", "Error: {0}"},
            {"list.title", "{0} - contenido"},
            {"list.name", "Nombre"},
            {"list.size", "Tama\u00f1o"},
            {"list.packed", "Comprimido"},
            {"list.modified", "Modificado"},
            {"list.method", "M\u00e9todo"},
            {"list.total", "{0} elementos, {1}"},
            {"list.empty", "El archivo comprimido est\u00e1 vac\u00edo."},
            {"info.title", "{0} - informaci\u00f3n"},
            {"info.file", "Archivo"},
            {"info.category", "Categor\u00eda"},
            {"info.type", "Tipo"},
            {"info.description", "Descripci\u00f3n"},
            {"info.confidence", "Fiabilidad"},
            {"install.title", "Arcana - men\u00fa del Explorador"},
            {"install.done", "Se ha a\u00f1adido el men\u00fa Arcana para archivos y carpetas (usuario actual).\nSustituye las antiguas entradas de Arcana, si las hab\u00eda."},
            {"install.win11", "En Windows 11 est\u00e1 en \"Mostrar m\u00e1s opciones\" (May\u00fas+F10)."},
            {"install.severalJars", "Atenci\u00f3n: varios JAR de Arcana en {0}. Conserve solo uno."},
            {"install.failed", "No se pudo instalar el men\u00fa: {0}"},
            {"install.java", "Java usado por el men\u00fa: {0}"},
            {"update.done", "El men\u00fa Arcana se ha actualizado (usuario actual)."},
            {"splash.starting", "Iniciando..."},
            {"uninstall.done", "Se ha quitado el men\u00fa Arcana."},
        };
    }
}
