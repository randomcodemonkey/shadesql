package org.randomcodemonkey.shadesql;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.scheduling.annotation.EnableScheduling;

/** ShadeSQL: PostgreSQL databases with ZFS snapshots, forks and a name based proxy. */
@SpringBootApplication
@EnableScheduling
@ComponentScan(basePackages = {"org.randomcodemonkey.shadesql", "org.randomcodemonkey.genus"})
public class ShadeSqlApplication {

  public static void main(String[] args) {
    SpringApplication.run(ShadeSqlApplication.class, args);
  }
}
