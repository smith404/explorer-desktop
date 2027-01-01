// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.api.common;

/**
 * Someone who uses the application.
 *
 * @param id never changes, and is never given to someone else
 * @param name for people to read. It can change
 */
public record Person(String id, String name) {
}
