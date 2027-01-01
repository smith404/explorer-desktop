// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.api.content;

import com.explorerdesktop.api.content.TourService.TourSummary;
import com.explorerdesktop.api.security.Users;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Guided tours, for the people who take them. */
@RestController
@RequestMapping("/api/tours")
public class TourController {

    private final TourService tours;

    /** Where someone is in a tour. */
    public record Progress(@Min(0) @Max(49) int stop, boolean finished) {
    }

    public TourController(TourService tours) {
        this.tours = tours;
    }

    @GetMapping
    public List<TourSummary> list(Authentication user) {
        return tours.list(Users.person(user).id(), Users.maySeeResults(user), Users.mayEdit(user));
    }

    @PutMapping("/{id}/progress")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void progress(@PathVariable UUID id, @Valid @RequestBody Progress progress, Authentication user) {
        tours.progress(id, progress.stop(), progress.finished(), Users.person(user).id(), Users.maySeeResults(user), Users.mayEdit(user));
    }
}
