package com.example.springbatchtest.job

import javax.sql.DataSource
import java.sql.Connection
import com.example.springbatchtest.Product
import org.slf4j.LoggerFactory
import org.springframework.batch.core.Job
import org.springframework.batch.core.ExitStatus
import org.springframework.batch.core.Step
import org.springframework.batch.core.StepExecution
import org.springframework.batch.core.StepExecutionListener
import org.springframework.batch.core.job.builder.JobBuilder
import org.springframework.batch.core.repository.JobRepository
import org.springframework.batch.core.step.builder.StepBuilder
import org.springframework.batch.item.ItemWriter
import org.springframework.batch.item.database.JdbcCursorItemReader
import org.springframework.batch.item.database.builder.JdbcCursorItemReaderBuilder
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.jdbc.core.DataClassRowMapper
import org.springframework.jdbc.datasource.DelegatingDataSource
import org.springframework.transaction.PlatformTransactionManager
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Proxy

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

    /** Reader가 획득한 커넥션을 추적하기 위한 변수 */
    @Volatile
    private var readerConnection: Connection? = null

    /** Reader 커넥션의 close()가 호출되었는지 추적 */
    @Volatile
    private var readerConnectionClosed = false

    private var getConnectionCount = 0
    private var closeCount = 0

    /**
     * DataSource를 프록시로 감싸서 커넥션 획득/반환 시점을 추적한다.
     * - getConnection(): 커넥션 획득 로그 + readerConnection에 저장
     * - close(): 커넥션 반환 로그 + readerConnectionClosed = true
     */
    private fun connectionTrackingDataSource(): DataSource {
        return object : DelegatingDataSource(dataSource) {
            override fun getConnection(): Connection {
                val realConn = super.getConnection()
                val connHash = realConn.hashCode()
                getConnectionCount++
                log.info(
                    "[Cursor Proof] 커넥션 획득 #{} - hashCode={}, isClosed={}",
                    getConnectionCount,
                    connHash,
                    realConn.isClosed
                )
                readerConnectionClosed = false

                val handler = InvocationHandler { _, method, args ->
                    when (method.name) {
                        "close" -> {
                            readerConnectionClosed = true
                            closeCount++
                            log.info("[Cursor Proof] 커넥션 close() #{} 호출됨 - hashCode={}", closeCount, connHash)
                            method.invoke(realConn, *(args ?: emptyArray()))
                        }
                        "toString" -> realConn.toString()
                        "hashCode" -> realConn.hashCode()
                        "equals" -> args?.firstOrNull() === realConn
                        else -> method.invoke(realConn, *(args ?: emptyArray()))
                    }
                }

                val proxy = Proxy.newProxyInstance(
                    Connection::class.java.classLoader,
                    arrayOf(Connection::class.java),
                    handler
                ) as Connection

                readerConnection = proxy
                return proxy
            }
        }
    }

    @Bean
    fun cursorConnectionProofReader(): JdbcCursorItemReader<Product> {
        return JdbcCursorItemReaderBuilder<Product>()
            .name("cursorConnectionProofReader")
            .dataSource(connectionTrackingDataSource())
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
                log.info(
                    "[Cursor Proof] Writer 중 커넥션 상태 - close()호출={}, isClosed={}",
                    readerConnectionClosed,
                    readerConnection?.isClosed
                )
                Thread.sleep(2000)
                log.info(
                    "[Cursor Proof] 2초 대기 후 커넥션 상태 - close()호출={}, isClosed={}",
                    readerConnectionClosed,
                    readerConnection?.isClosed
                )
            })
            .listener(object : StepExecutionListener {
                override fun afterStep(stepExecution: StepExecution): ExitStatus? {
                    log.info(
                        "[Cursor Proof] Step 종료 후 - close() 호출됨={}, isClosed={}",
                        readerConnectionClosed,
                        readerConnection?.isClosed
                    )
                    return null
                }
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