// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.dataset;

/** A value does not fit its column. Trying again gives the same value, so it does not help. */
public class UnstorableValueException extends DatasetException {

    private static final long serialVersionUID = 1L;

    public UnstorableValueException(String message, Throwable cause) {
        super(message, cause);
    }
}
