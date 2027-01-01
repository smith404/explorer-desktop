// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.api.content;

import com.explorerdesktop.api.common.Audit;
import com.explorerdesktop.api.common.Person;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.NoSuchElementException;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Keeps the pictures that guides and articles show. */
@Service
public class ImageService {

    private static final int MAX_BYTES = 3 * 1024 * 1024;
    private final JdbcClient db;
    private final Audit audit;

    /** A picture. */
    public record Image(String type, ByteArrayResource data) {
    }

    public ImageService(JdbcClient db, Audit audit) {
        this.db = db;
        this.audit = audit;
    }

    /** The address of a picture depends only on its data. */
    public static String idOf(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** What stops a file from being used as a picture, or null if nothing does. */
    public static String problem(byte[] data) {
        if (data.length > MAX_BYTES) {
            return "The picture is larger than 3 MB";
        }
        return typeOf(data) == null ? "Use a PNG, JPEG, GIF or WebP picture" : null;
    }

    /** Goes by the data and not by what the sender says. SVG is left out because it can hold scripts. */
    private static String typeOf(byte[] data) {
        String start = new String(data, 0, Math.min(data.length, 12), StandardCharsets.ISO_8859_1);
        if (start.startsWith("\u0089PNG\r\n")) {
            return "image/png";
        }
        if (start.startsWith("\u00ff\u00d8\u00ff")) {
            return "image/jpeg";
        }
        if (start.startsWith("GIF8")) {
            return "image/gif";
        }
        return start.startsWith("RIFF") && start.endsWith("WEBP") ? "image/webp" : null;
    }

    @Transactional
    public String add(byte[] data, Person actor) {
        String problem = problem(data);
        if (problem != null) {
            throw new IllegalArgumentException(problem);
        }
        String id = idOf(data);
        int added = db.sql("""
                INSERT INTO content_image (id, type, data)
                SELECT ?, ?, ? WHERE NOT EXISTS (SELECT 1 FROM content_image WITH (UPDLOCK, HOLDLOCK) WHERE id = ?)""")
                .params(id, typeOf(data), data, id).update();
        if (added > 0) {
            audit.record(actor, "IMAGE_ADDED", id, typeOf(data));
        }
        return id;
    }

    public boolean exists(String id) {
        return db.sql("SELECT COUNT(*) FROM content_image WHERE id = ?").param(id).query(Integer.class).single() > 0;
    }

    public Image get(String id) {
        return db.sql("SELECT type, data FROM content_image WHERE id = ?").param(id)
                .query((row, n) -> new Image(row.getString("type"), new ByteArrayResource(row.getBytes("data")))).optional()
                .orElseThrow(() -> new NoSuchElementException("Picture not found"));
    }
}
