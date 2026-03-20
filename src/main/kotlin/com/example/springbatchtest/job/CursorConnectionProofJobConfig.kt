package com.example.springbatchtest.job

import javax.sql.DataSource
import com.example.springbatchtest.Product
import org.slf4j.LoggerFactory
import org.springframework.batch.core.Job
import org.springframework.batch.core.Step
import org.springframework.batch.core.job.builder.JobBuilder
import org.springframework.batch.core.repository.JobRepository
import org.springframework.batch.core.step.builder.StepBuilder
import org.springframework.batch.item.ItemWriter
import org.springframework.batch.item.database.JdbcCursorItemReader
import org.springframework.batch.item.database.builder.JdbcCursorItemReaderBuilder
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.jdbc.core.DataClassRowMapper
import org.springframework.transaction.PlatformTransactionManager

/**
 * 증명 3: JdbcCursorItemReader는 Step 전체에서 하나의 DB Connection을 유지한다.
 * Writer 실행 중에도 Reader의 커넥션이 닫히지 않는다.
 *
 * 확인 포인트:
 * - Reader open 시 커넥션 획득 로그
 * - Writer 내에서 Thread.sleep() 후에도 같은 커넥션이 유지됨
 * - Step 종료 시 커넥션 반환 로그
 * - DEBUG 로그에서 "Opening JDBC cursor" / "Closing JDBC cursor" 확인
 *
 * 실행 방법:
 *   CLI: ./gradlew bootRun --args='--spring.batch.job.name=cursorConnectionProofJob'
 *   IntelliJ: Run Configuration → Program arguments에 --spring.batch.job.name=cursorConnectionProofJob 입력
 */
@Configuration
class CursorConnectionProofJobConfig(
    private val jobRepository: JobRepository,
    private val transactionManager: PlatformTransactionManager,
    private val dataSource: DataSource,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Bean
    fun cursorConnectionProofReader(): JdbcCursorItemReader<Product> {
        return JdbcCursorItemReaderBuilder<Product>()
            .name("cursorConnectionProofReader")
            .dataSource(dataSource)
            .sql("SELECT id, name, price FROM product ORDER BY id")
            .rowMapper(DataClassRowMapper(Product::class.java))
            .build()
    }

    @Bean
    fun cursorConnectionProofStep(): Step {
        return StepBuilder("cursorConnectionProofStep", jobRepository)
            .chunk<Product, Product>(3, transactionManager)
            .reader(cursorConnectionProofReader())
            .writer(ItemWriter { items ->
                log.info("[Cursor Proof] Writer 시작 - items: {}", items.map { it.name })
                log.info("[Cursor Proof] Writer에서 2초 대기... (이 동안 Reader 커넥션이 유지되는지 확인)")
                Thread.sleep(2000)
                log.info("[Cursor Proof] Writer 완료 - Reader 커넥션은 여전히 열려있음 (Step 종료 시까지 유지)")
            })
            .build()
    }

    @Bean
    fun cursorConnectionProofJob(): Job {
        return JobBuilder("cursorConnectionProofJob", jobRepository)
            .start(cursorConnectionProofStep())
            .build()
    }
}