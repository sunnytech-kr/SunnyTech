DROP ALIAS UTC_TIMESTAMP;
CREATE ALIAS UTC_TIMESTAMP AS '
java.time.LocalDateTime utcTimestamp(int precision) {
    return java.time.LocalDateTime.of(2000, 1, 2, 0, 0);
}
';
