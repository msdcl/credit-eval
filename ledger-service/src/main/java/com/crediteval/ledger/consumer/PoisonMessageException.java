package com.crediteval.ledger.consumer;

/**
 * Marks a Kafka payload that can never succeed no matter how many times it is
 * redelivered — malformed JSON, or a record missing the required decisionId.
 *
 * The error handler is configured to treat this as non-retryable: such a record
 * is routed straight to the dead-letter topic instead of burning the retry budget
 * (and holding up the partition) on a message that will fail identically every
 * time. Transient failures (e.g. a brief DB outage) throw ordinary exceptions and
 * are retried normally.
 */
public class PoisonMessageException extends RuntimeException {
    public PoisonMessageException(String message) {
        super(message);
    }

    public PoisonMessageException(String message, Throwable cause) {
        super(message, cause);
    }
}
