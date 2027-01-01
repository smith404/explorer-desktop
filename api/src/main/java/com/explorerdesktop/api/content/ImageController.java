// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.api.content;

import com.explorerdesktop.api.content.ImageService.Image;
import com.explorerdesktop.api.security.ContentEditorOnly;
import com.explorerdesktop.api.security.Users;
import java.time.Duration;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Pictures in guides and articles. */
@RestController
@RequestMapping("/api/images")
public class ImageController {

    private final ImageService images;

    /** Identifier of a stored picture. */
    public record Added(String id) {
    }

    public ImageController(ImageService images) {
        this.images = images;
    }

    @GetMapping("/{id}")
    public ResponseEntity<Resource> get(@PathVariable String id) {
        Image image = images.get(id);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(image.type()))
                .cacheControl(CacheControl.maxAge(Duration.ofDays(30)).cachePrivate().immutable()).body(image.data());
    }

    @ContentEditorOnly
    @PostMapping(consumes = "image/*")
    @ResponseStatus(HttpStatus.CREATED)
    public Added add(@RequestBody byte[] data, Authentication user) {
        return new Added(images.add(data, Users.person(user)));
    }
}
