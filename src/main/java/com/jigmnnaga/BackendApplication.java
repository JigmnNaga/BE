package com.jigmnnaga;

import com.jigmnnaga.global.util.TimeZones;
import java.util.TimeZone;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class BackendApplication {

	public static void main(String[] args) {
		useSeoulTimeZone();
		SpringApplication.run(BackendApplication.class, args);
	}

	/**
	 * JVM 기본 시간대를 Asia/Seoul로 고정한다.
	 *
	 * <p>앱은 모든 시각을 KST LocalDateTime으로 만들고, JDBC는 serverTimezone=Asia/Seoul로 접속한다.
	 * JVM 기본 시간대가 UTC면 LocalDateTime → Timestamp 변환이 UTC로 해석된 뒤 서울 시각으로 바뀌어
	 * DATETIME 컬럼에 9시간 밀려 저장되므로, 실행 환경과 관계없이 두 기준을 맞춘다.</p>
	 */
	static void useSeoulTimeZone() {
		TimeZone.setDefault(TimeZone.getTimeZone(TimeZones.SEOUL));
	}

}
