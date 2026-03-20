package com.example.springbatchtest.job

import javax.sql.DataSource
import com.example.springbatchtest.Product
import org.slf4j.LoggerFactory
import org.springframework.batch.core.Job
import org.springframework.batch.core.Step
import org.springframework.batch.core.job.builder.JobBuilder
import org.springframework.batch.core.repository.JobRepository
import org.springframework.batch.core.step.builder.StepBuilder
import org.springframework.batch.core.step.tasklet.Tasklet
import org.springframework.batch.item.ExecutionContext
import org.springframework.batch.item.database.Order
import org.springframework.batch.item.database.builder.JdbcPagingItemReaderBuilder
import org.springframework.batch.repeat.RepeatStatus
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.jdbc.core.DataClassRowMapper
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.springframework.transaction.PlatformTransactionManager

/**
 * 증명 2: JdbcPagingItemReader는 모든 DB에서 keyset pagination(WHERE id > ?)을 사용한다.
 *
 * H2, PostgreSQL, MySQL 각각에서 JdbcPagingItemReader를 실행하고,
 * DEBUG 로그에서 생성되는 SQL을 비교한다.
 *
 * 확인 포인트:
 * - 첫 페이지: ORDER BY id ASC + row 제한 (DB마다 문법만 다름)
 * - 이후 페이지: WHERE ((id > ?)) ORDER BY id ASC + row 제한
 * - OFFSET은 사용하지 않음 → keyset 방식임을 증명
 *
 * 사전 준비:
 *   docker compose up -d
 *
 * 실행 방법:
 *   CLI: ./gradlew bootRun --args='--spring.batch.job.name=keysetPagingProofJob'
 *   IntelliJ: Run Configuration → Program arguments에 --spring.batch.job.name=keysetPagingProofJob 입력
 */
@Configuration
class KeysetPagingProofJobConfig(
    private val jobRepository: JobRepository,
    private val transactionManager: PlatformTransactionManager,
    private val dataSource: DataSource,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    private fun runPagingReaderAndLogSql(ds: DataSource, dbName: String) {
        val reader = JdbcPagingItemReaderBuilder<Product>()
            .name("${dbName}KeysetReader")
            .dataSource(ds)
            .selectClause("SELECT id, name, price")
            .fromClause("FROM product")
            .sortKeys(mapOf("id" to Order.ASCENDING))
            .pageSize(3)
            .rowMapper(DataClassRowMapper(Product::class.java))
            .build()

        reader.afterPropertiesSet()
        reader.open(ExecutionContext())

        log.info("[Keyset Proof][{}] ========== Reading Start ==========", dbName)
        var item = reader.read()
        var count = 0
        while (item != null) {
            count++
            log.info("[Keyset Proof][{}] read #{} → {}", dbName, count, item)
            item = reader.read()
        }
        log.info("[Keyset Proof][{}] ========== {} items read ==========", dbName, count)
        log.info("[Keyset Proof][{}] → 위 DEBUG 로그에서 'SQL used for reading' 확인", dbName)
        log.info("[Keyset Proof][{}] → 첫 페이지: WHERE 없음 / 이후: WHERE ((id > ?)) = keyset", dbName)

        reader.close()
    }

    @Bean
    fun h2KeysetStep(): Step {
        return StepBuilder("h2KeysetStep", jobRepository)
            .tasklet({ _, _ ->
                log.info("")
                log.info("[Keyset Proof] ===== H2 =====")
                runPagingReaderAndLogSql(dataSource, "H2")
                RepeatStatus.FINISHED
            }, transactionManager)
            .build()
    }

    @Bean
    fun postgresKeysetStep(): Step {
        return StepBuilder("postgresKeysetStep", jobRepository)
            .tasklet({ _, _ ->
                log.info("")
                log.info("[Keyset Proof] ===== PostgreSQL =====")
                val ds = DriverManagerDataSource(
                    "jdbc:postgresql://localhost:5432/batchdb", "batch", "batch"
                )
                runPagingReaderAndLogSql(ds, "PostgreSQL")
                RepeatStatus.FINISHED
            }, transactionManager)
            .build()
    }

    @Bean
    fun mysqlKeysetStep(): Step {
        return StepBuilder("mysqlKeysetStep", jobRepository)
            .tasklet({ _, _ ->
                log.info("")
                log.info("[Keyset Proof] ===== MySQL =====")
                val ds = DriverManagerDataSource(
                    "jdbc:mysql://localhost:3306/batchdb", "root", "batch"
                )
                runPagingReaderAndLogSql(ds, "MySQL")
                RepeatStatus.FINISHED
            }, transactionManager)
            .build()
    }

    @Bean
    fun keysetPagingProofJob(): Job {
        return JobBuilder("keysetPagingProofJob", jobRepository)
            .start(h2KeysetStep())
            .next(postgresKeysetStep())
            .next(mysqlKeysetStep())
            .build()
    }
}
