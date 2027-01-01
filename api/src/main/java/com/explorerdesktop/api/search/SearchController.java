// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.api.search;

import com.explorerdesktop.api.search.SearchService.Hit;
import com.explorerdesktop.api.security.Users;
import java.util.List;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The search on the home page. */
@RestController
public class SearchController {

    private static final int MAX_QUERY = 200;
    private final SearchService search;

    public SearchController(SearchService search) {
        this.search = search;
    }

    @GetMapping("/api/search")
    public List<Hit> search(@RequestParam("q") String query, Authentication user) {
        if (query.length() > MAX_QUERY) {
            throw new IllegalArgumentException("Search for something shorter");
        }
        return search.search(query, Users.maySeeResults(user), Users.mayEditTools(user), Users.mayEditContent(user));
    }
}
