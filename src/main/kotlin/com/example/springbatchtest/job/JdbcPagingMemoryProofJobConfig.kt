package com.example.springbatchtest.job

import javax.sql.DataSource
import com.example.springbatchtest.Product
import org.slf4j.LoggerFactory
import org.springframework.batch.core.Job
import org.springframework.batch.core.Step
import org.springframework.batch.core.job.builder.JobBuilder
import org.springframework.batch.core.repository.JobRepository
import org.springframework.batch.core.step.builder.StepBuilder
import org.springframework.batch.item.ItemProcessor
import org.springframework.batch.item.ItemWriter
import org.springframework.batch.item.database.JdbcPagingItemReader
import org.springframework.batch.item.database.Order
import org.springframework.batch.item.database.builder.JdbcPagingItemReaderBuilder
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.jdbc.core.DataClassRowMapper
import org.springframework.transaction.PlatformTransactionManager

/**
 * 증명 1: ItemReader는 DB에서 한 건씩 읽는 게 아니라,
 * pageSize(=chunkSize) 만큼 한번에 메모리에 올린 뒤 iterator로 하나씩 반환한다.
 *
 * 확인 포인트:
 * - SQL 실행 로그가 pageSize(3) 단위로 찍힌다 (10건 → SQL 4번)
 * - read() 호출은 10번이지만, 실제 쿼리는 4번만 실행된다
 *
 * 실행 방법:
 *   CLI: ./gradlew bootRun --args='--spring.batch.job.name=pagingMemoryProofJob'
 *   IntelliJ: Run Configuration → Program arguments에 --spring.batch.job.name=pagingMemoryProofJob 입력
 */
@Configuration
class JdbcPagingMemoryProofJobConfig(
    private val jobRepository: JobRepository,
    private val transactionManager: PlatformTransactionManager,
    private val dataSource: DataSource,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Bean
    fun pagingMemoryProofReader(): JdbcPagingItemReader<Product> {
        return JdbcPagingItemReaderBuilder<Product>()
            .name("pagingMemoryProofReader")
            .dataSource(dataSource)
            .selectClause("SELECT id, name, price")
            .fromClause("FROM product")
            .sortKeys(mapOf("id" to Order.ASCENDING))
// pageSize를 안 넣어도 기본값이 10
//            .pageSize(3)
            .rowMapper(DataClassRowMapper(Product::class.java))
            .build()
    }

    @Bean
    fun pagingMemoryProofStep(): Step {
        var readCount = 0

        return StepBuilder("pagingMemoryProofStep", jobRepository)
            .chunk<Product, Product>(3, transactionManager)
            .reader(pagingMemoryProofReader())
            .processor(ItemProcessor { item ->
                readCount++
                log.info("[Memory Proof] read() 호출 #{} → {}", readCount, item)
                item
            })
            .writer(ItemWriter { items ->
                log.info("[Memory Proof] writer 호출 → chunk size: {}", items.size())
            })
            .build()
    }

    @Bean
    fun pagingMemoryProofJob(): Job {
        return JobBuilder("pagingMemoryProofJob", jobRepository)
            .start(pagingMemoryProofStep())
            .build()
    }
}