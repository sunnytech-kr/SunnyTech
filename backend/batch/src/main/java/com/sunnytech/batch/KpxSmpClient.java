package com.sunnytech.batch;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.regex.Pattern;

/** EPSIS 시간별 SMP (040202). Read only the numeric grid assignments, never execute the script. */
final class KpxSmpClient {
  private static final URI ENDPOINT =
      URI.create("https://epsis.kpx.or.kr/epsisnew/selectEkmaSmpShd.ajax");
  private static final Pattern CELL =
      Pattern.compile("c([0-9]{1,2}) = textFormmat\\(\"([^\"]*)\",count\\);");
  private static final Pattern DAY =
      Pattern.compile("gridData\\.push\\(\\{\"Date\":\"([0-9]{4}/[0-9]{2}/[0-9]{2})\",");
  private static final DateTimeFormatter BASIC = DateTimeFormatter.BASIC_ISO_DATE;
  private final HttpClient client =
      HttpClient.newBuilder()
          .version(HttpClient.Version.HTTP_1_1)
          .connectTimeout(Duration.ofSeconds(10))
          .build();

  void read(ImportJob job, ImportJob.Rows output) throws IOException, InterruptedException {
    for (var begin = job.from(); begin.isBefore(job.to()); ) {
      LocalDate end = begin.withDayOfMonth(begin.lengthOfMonth());
      if (!end.isBefore(job.to())) end = job.to().minusDays(1);
      for (String region : List.of("MAINLAND", "JEJU")) {
        String form =
            "beginDate="
                + BASIC.format(begin)
                + "&endDate="
                + BASIC.format(end)
                + "&selYear=&selMonth=&selKind="
                + (region.equals("MAINLAND") ? "land" : "jeju")
                + "&locale=";
        var request =
            HttpRequest.newBuilder(ENDPOINT)
                .timeout(Duration.ofSeconds(30))
                .header("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
                .POST(HttpRequest.BodyPublishers.ofString(form))
                .build();
        Thread.sleep(500);
        var response = client.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) throw new IOException("EPSIS unavailable");
        parse(response.body(), region, begin, end, output);
      }
      begin = end.plusDays(1);
    }
  }

  static void parse(
      String body, String region, LocalDate from, LocalDate last, ImportJob.Rows output)
      throws IOException {
    int hour = 0;
    int days = 0;
    BigDecimal[] prices = new BigDecimal[24];
    for (String raw : body.lines().toList()) {
      String line = raw.strip();
      var cell = CELL.matcher(line);
      if (cell.matches()) {
        int column = Integer.parseInt(cell.group(1));
        // Columns 25 to 27 contain daily summaries.
        if (column > 24) continue;
        if (column != hour + 1) throw new IOException("Unexpected EPSIS columns");
        String price = cell.group(2);
        prices[hour++] = price.isEmpty() ? null : new BigDecimal(price);
        continue;
      }
      var day = DAY.matcher(line);
      if (!day.matches()) continue;
      LocalDate date = LocalDate.parse(day.group(1).replace('/', '-'));
      if (hour != 24 || date.isBefore(from) || date.isAfter(last))
        throw new IOException("Unexpected EPSIS date or hour");
      for (int h = 0; h < 24; h++) output.add(region, date.atTime(h, 0), prices[h], null);
      days++;
      hour = 0;
    }
    if (hour != 0 || days != last.toEpochDay() - from.toEpochDay() + 1)
      throw new IOException("Incomplete EPSIS response");
  }
}
