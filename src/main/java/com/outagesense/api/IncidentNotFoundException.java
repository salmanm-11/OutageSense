package com.outagesense.api;

/**
 * Thrown when a requested incident ID does not exist.
 */
public class IncidentNotFoundException extends RuntimeException {

    /**
     * Creates an exception for the missing incident identifier.
     *
     * @param id requested incident ID
     */
    public IncidentNotFoundException(String id) {
        super("Incident not found: " + id);
    }
}
