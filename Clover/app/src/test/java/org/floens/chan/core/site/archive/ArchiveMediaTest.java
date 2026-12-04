/*
 * Clover - 4chan browser https://github.com/Floens/Clover/
 * Copyright (C) 2014  Floens
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */
package org.floens.chan.core.site.archive;

import org.junit.Test;

import okhttp3.HttpUrl;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class ArchiveMediaTest {
    @Test
    public void registeredHostsBelongToTheirArchive() {
        Archive archive = new Archive("Test", "archive.example.org");
        ArchiveMedia.register(archive, HttpUrl.parse("https://media.example.org/g/image/1/2/3.jpg"));

        String url = "https://media.example.org/g/thumb/1/2/3s.jpg";
        assertEquals("media.example.org", ArchiveMedia.archiveHost(url));
        assertSame(archive, ArchiveMedia.archiveFor(url));
        assertFalse(ArchiveMedia.isChecked(url));
        assertNull(ArchiveMedia.archiveHost("https://other.example.org/3.jpg"));
        assertNull(ArchiveMedia.archiveHost("not a url"));
    }

    @Test
    public void fourChanFilesAreNotArchiveHosts() {
        Archive archive = new Archive("Test", "archive.example.org");
        ArchiveMedia.register(archive, HttpUrl.parse("https://i.4cdn.org/g/123.jpg"));

        assertNull(ArchiveMedia.archiveHost("https://i.4cdn.org/g/123.jpg"));
        assertTrue(ArchiveMedia.is4chan("i.4cdn.org"));
        assertTrue(ArchiveMedia.is4chan("boards.4chan.org"));
        assertFalse(ArchiveMedia.is4chan("desu-usergeneratedcontent.xyz"));
    }

    @Test
    public void otherAnswersAreNotChecks() {
        Archive archive = new Archive("Test", "archive.example.org");
        ArchiveMedia.register(archive, HttpUrl.parse("https://img.example.net/v/1.png"));

        // Without the cf-mitigated header a 403 is just an error, and a 200 is never a check
        ArchiveMedia.onResponse("https://img.example.net/v/1.png", 403, null);
        ArchiveMedia.onResponse("https://img.example.net/v/1.png", 200, "challenge");
        assertFalse(ArchiveMedia.isChecked("https://img.example.net/v/1.png"));
    }
}
