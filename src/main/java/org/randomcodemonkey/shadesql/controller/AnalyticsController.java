package org.randomcodemonkey.shadesql.controller;

import org.randomcodemonkey.shadesql.service.AnalyticsService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Service wide analytics mode and the reports it produces. */
@RestController
@RequestMapping("/api/analytics")
public class AnalyticsController {

  public record StartRequest(Integer minutes) {}

  private final AnalyticsService analytics;

  public AnalyticsController(AnalyticsService analytics) {
    this.analytics = analytics;
  }

  @GetMapping
  public AnalyticsService.Status status() {
    return analytics.status();
  }

  @PostMapping
  public AnalyticsService.Status start(@RequestBody(required = false) StartRequest request) {
    int minutes = request == null || request.minutes() == null ? 5 : request.minutes();
    return analytics.start(minutes);
  }

  @PostMapping("/stop")
  public AnalyticsService.Status stop() {
    return analytics.stop();
  }

  @GetMapping("/reports/{id}")
  public AnalyticsService.AnalyticsReport report(@PathVariable String id) {
    return analytics.report(id);
  }

  @DeleteMapping("/reports/{id}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void deleteReport(@PathVariable String id) {
    analytics.deleteReport(id);
  }
}
