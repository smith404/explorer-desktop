// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.api.transfer;

import com.explorerdesktop.api.security.EditorOnly;
import com.explorerdesktop.api.security.Users;
import com.explorerdesktop.api.transfer.TransferService.Outcome;
import com.explorerdesktop.api.transfer.TransferService.Rights;
import java.util.List;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Tools, lists and pages as files that can be edited elsewhere, for example by an AI coding agent. Tool Admins move tools and lists, and Content Admins move pages. */
@EditorOnly
@RestController
@RequestMapping("/api/packages")
public class TransferController {

    private final TransferService transfer;
    private final AgentInstructions instructions;

    public TransferController(TransferService transfer, AgentInstructions instructions) {
        this.transfer = transfer;
        this.instructions = instructions;
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    public String export(@RequestParam List<UUID> id, @RequestParam(required = false) Integer version, @RequestParam(defaultValue = "false") boolean lists,
            Authentication user) {
        return transfer.export(id, version, lists, rights(user), Users.person(user));
    }

    /** Says what an import would do. */
    @PostMapping("/check")
    public List<Outcome> check(@RequestBody String file, Authentication user) {
        return transfer.check(file, rights(user));
    }

    @PostMapping
    public List<Outcome> load(@RequestBody String file, @RequestParam(defaultValue = "false") boolean overwrite, Authentication user) {
        return transfer.load(file, overwrite, rights(user), Users.person(user));
    }

    /** JSON Schema of a package file. */
    @GetMapping(path = "/schema", produces = MediaType.APPLICATION_JSON_VALUE)
    public String schema() {
        return instructions.schema();
    }

    /** Everything a program or person needs to know to write a package file. */
    @GetMapping(path = "/instructions", produces = "text/markdown;charset=UTF-8")
    public String instructions(Authentication user) {
        return instructions.text(Users.mayEditTools(user), Users.mayEditContent(user));
    }

    private static Rights rights(Authentication user) {
        return new Rights(Users.mayEditTools(user), Users.mayEditContent(user));
    }
}
