// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.api.lists;

import com.explorerdesktop.api.lists.ListService.Choices;
import com.explorerdesktop.api.security.ResultReaderOnly;
import com.explorerdesktop.api.security.Users;
import java.util.NoSuchElementException;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Choices for the inputs of a tool. */
@RestController
@ResultReaderOnly
@RequestMapping("/api/lists")
public class ListController {

    private final ListService lists;

    public ListController(ListService lists) {
        this.lists = lists;
    }

    @GetMapping("/choices")
    public Choices choices(@RequestParam String name, @RequestParam(defaultValue = "LIVE") String environment, Authentication user) {
        if (!Users.canSeeEnvironment(user, environment)) {
            throw new NoSuchElementException("List not found");
        }
        return lists.choices(name, environment, Users.mayRun(user));
    }
}
