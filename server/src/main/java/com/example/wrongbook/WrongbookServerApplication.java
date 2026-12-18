package com.example.wrongbook;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.EnableScheduling;

import java.time.Clock;
import java.time.ZoneId;

@SpringBootApplication
@EnableScheduling
public class WrongbookServerApplication {

	@Bean
	Clock learningClock(@Value("${spring.jackson.time-zone}") String timeZone) {
		return Clock.system(ZoneId.of(timeZone));
	}

	public static void main(String[] args) {
		SpringApplication.run(WrongbookServerApplication.class, args);
	}

}
