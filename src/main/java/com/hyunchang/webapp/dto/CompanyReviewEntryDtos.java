package com.hyunchang.webapp.dto;

public final class CompanyReviewEntryDtos {
    private CompanyReviewEntryDtos() {}

    public record Request(String password) {
        @Override
        public String toString() {
            return "ReviewEntryRequest[password=REDACTED]";
        }
    }

    public record Ticket(String ticket) {
        @Override
        public String toString() {
            return "ReviewEntryTicket[ticket=REDACTED]";
        }
    }

    public record Entry(String hash, long expires) {}
}
