// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.api.content;

import com.explorerdesktop.api.content.ContentService.ContentSummary;
import com.explorerdesktop.api.content.ContentService.Edition;
import com.explorerdesktop.api.content.ContentService.LibraryEntry;
import com.explorerdesktop.api.content.ContentService.Published;
import com.explorerdesktop.api.content.ContentService.VersionSummary;
import com.explorerdesktop.api.security.ContentEditorOnly;
import com.explorerdesktop.api.security.Users;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Help pages, links and tours. Everyone can read what is published; Content Admins write them. */
@RestController
@RequestMapping("/api/content")
public class ContentController {

    private final ContentService content;

    /** A new page. */
    public record NewContent(@NotNull ContentKind kind, @NotBlank @Size(max = 100) String title) {
    }

    /** An edited page and the version it was based on. */
    public record Edit(int version, int revision, @NotNull @Valid Content content) {
    }

    /** The saved draft to publish. */
    public record Publication(int version, int revision) {
    }

    /** Identifier of something new. */
    public record Created(UUID id) {
    }

    public ContentController(ContentService content) {
        this.content = content;
    }

    /** Everything the user can read. */
    @GetMapping("/library")
    public List<LibraryEntry> library(Authentication user) {
        return content.library(Users.maySeeResults(user), Users.mayEdit(user));
    }

    @GetMapping("/{id}")
    public Published read(@PathVariable UUID id, Authentication user) {
        return content.published(id, Users.mayEdit(user));
    }

    @ContentEditorOnly
    @GetMapping
    public List<ContentSummary> list() {
        return content.list();
    }

    @ContentEditorOnly
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Created create(@Valid @RequestBody NewContent page, Authentication user) {
        return new Created(content.create(page.kind(), page.title(), Users.person(user)));
    }

    @ContentEditorOnly
    @GetMapping("/{id}/draft")
    public Edition latest(@PathVariable UUID id) {
        return content.latest(id);
    }

    @ContentEditorOnly
    @GetMapping("/{id}/versions")
    public List<VersionSummary> versions(@PathVariable UUID id) {
        return content.versions(id);
    }

    @ContentEditorOnly
    @GetMapping("/{id}/versions/{version}")
    public Content version(@PathVariable UUID id, @PathVariable int version) {
        return content.version(id, version);
    }

    @ContentEditorOnly
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID id, Authentication user) {
        content.delete(id, Users.person(user));
    }

    @ContentEditorOnly
    @PutMapping("/{id}/draft")
    public Edition save(@PathVariable UUID id, @Valid @RequestBody Edit edit, Authentication user) {
        return content.save(id, edit.version(), edit.revision(), edit.content(), Users.person(user));
    }

    @ContentEditorOnly
    @PostMapping("/{id}/publication")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void publish(@PathVariable UUID id, @RequestBody Publication saved, Authentication user) {
        content.publish(id, saved.version(), saved.revision(), Users.person(user));
    }

    @ContentEditorOnly
    @DeleteMapping("/{id}/publication")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unpublish(@PathVariable UUID id, Authentication user) {
        content.unpublish(id, Users.person(user));
    }
}
