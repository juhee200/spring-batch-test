# Spring Batch ItemReader Proof

Spring Batch의 `ItemReader` 동작 방식을 증명하는 프로젝트입니다.

## 기술 스택

- Kotlin, Spring Boot 3.5, Spring Batch 5.2
- H2 (in-memory), PostgreSQL, MySQL

## 사전 준비

### 1. Docker 컨테이너 실행 (`keysetPagingProofJob` 전용)

`keysetPagingProofJob`은 H2 외에 PostgreSQL, MySQL에서도 keyset pagination을 검증합니다.
이 Job을 실행하려면 먼저 Docker로 DB를 띄워야 합니다.

```bash
# Docker Desktop 실행 후
docker compose up -d
```

컨테이너가 정상 기동되었는지 확인:

```bash
docker compose ps
```

| 컨테이너 | 포트 | DB | 계정 |
|----------|------|----|------|
| batch-postgres | 5432 | batchdb | batch / batch |
| batch-mysql | 3306 | batchdb | root / batch |

각 컨테이너에 `product` 테이블과 seed 데이터 10건이 자동으로 생성됩니다.
(`docker/postgres/init.sql`, `docker/mysql/init.sql`)

데이터를 초기화하려면:

```bash
docker compose down -v && docker compose up -d
```

### 2. 나머지 Job은 Docker 불필요

`pagingMemoryProofJob`, `cursorConnectionProofJob`은 H2 인메모리 DB만 사용하므로 Docker 없이 바로 실행 가능합니다.

## 실행 방법

Job이 3개 등록되어 있으므로 `spring.batch.job.name`으로 실행할 Job을 지정해야 합니다.

### CLI

```bash
./gradlew bootRun --args='--spring.batch.job.name=pagingMemoryProofJob'
./gradlew bootRun --args='--spring.batch.job.name=keysetPagingProofJob'
./gradlew bootRun --args='--spring.batch.job.name=cursorConnectionProofJob'
```

### IntelliJ

Run Configuration > Program arguments에 아래 중 하나를 입력:

```
--spring.batch.job.name=pagingMemoryProofJob
--spring.batch.job.name=keysetPagingProofJob
--spring.batch.job.name=cursorConnectionProofJob
```

## Job 목록

| Job | 설명 | Docker 필요 |
|-----|------|:-----------:|
| `pagingMemoryProofJob` | ItemReader가 pageSize만큼 메모리에 일괄 로딩 후 iterator로 반환하는 것을 증명 | X |
| `keysetPagingProofJob` | JdbcPagingItemReader가 H2/PostgreSQL/MySQL에서 keyset pagination(WHERE id > ?)을 사용하는 것을 증명 | O |
| `cursorConnectionProofJob` | JdbcCursorItemReader가 Step 전체에서 하나의 DB Connection을 유지하는 것을 증명 | X |

## 새 Job 추가하는 법

1. `src/main/kotlin/com/example/springbatchtest/job/` 아래에 `@Configuration` 클래스 생성
2. `@Bean`으로 `Job`과 `Step`을 정의 (기존 Job 파일 참고)
3. 실행 시 `--spring.batch.job.name=새로운JobBean이름`으로 지정

예시:

```kotlin
@Configuration
class MyNewJobConfig(
    private val jobRepository: JobRepository,
    private val transactionManager: PlatformTransactionManager,
) {
    @Bean
    fun myNewStep(): Step {
        return StepBuilder("myNewStep", jobRepository)
            .tasklet({ _, _ -> RepeatStatus.FINISHED }, transactionManager)
            .build()
    }

    @Bean
    fun myNewJob(): Job {
        return JobBuilder("myNewJob", jobRepository)
            .start(myNewStep())
            .build()
    }
}
```

실행: `./gradlew bootRun --args='--spring.batch.job.name=myNewJob'`
