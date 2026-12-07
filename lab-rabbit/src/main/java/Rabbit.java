package br.unipam.lab;

import com.rabbitmq.client.Channel;
import com.rabbitmq.client.Connection;
import com.rabbitmq.client.ConnectionFactory;

import java.io.IOException;
import java.util.Map;

/**
 * Tudo o que a API e o worker compartilham sobre o RabbitMQ:
 * como conectar e quais filas existem.
 */
public final class Rabbit {

    /** Fila principal: pedidos aguardando processamento. */
    public static final String FILA_PEDIDOS = "pedidos";

    /** Dead letter queue: pedidos que o worker rejeitou. */
    public static final String FILA_DLQ = "pedidos.dlq";

    private Rabbit() { }

    /** Conecta ao RabbitMQ, tentando de novo enquanto ele ainda está subindo. */
    public static Connection conectar(String nomeDaConexao) throws InterruptedException {
        ConnectionFactory factory = new ConnectionFactory();
        factory.setHost(env("RABBIT_HOST", "localhost"));
        factory.setPort(Integer.parseInt(env("RABBIT_PORT", "5672")));
        factory.setUsername(env("RABBIT_USER", "aluno"));
        factory.setPassword(env("RABBIT_PASS", "aluno"));
        factory.setVirtualHost(env("RABBIT_VHOST", "/"));

        for (int tentativa = 1; ; tentativa++) {
            try {
                return factory.newConnection(nomeDaConexao);
            } catch (Exception e) {
                System.out.println("RabbitMQ ainda não respondeu (tentativa " + tentativa + "). Tentando de novo em 3 s...");
                Thread.sleep(3000);
            }
        }
    }

    /**
     * Declara as filas. Declarar é idempotente: se a fila já existe com a mesma
     * configuração, nada muda. Por isso a API e o worker podem chamar este método.
     */
    public static void declararFilas(Channel canal) throws IOException {
        // durable = true: a fila sobrevive a um reinício do RabbitMQ
        canal.queueDeclare(FILA_DLQ, true, false, false, null);

        // Mensagens rejeitadas na fila "pedidos" são enviadas para "pedidos.dlq"
        Map<String, Object> argumentos = Map.of(
                "x-dead-letter-exchange", "",
                "x-dead-letter-routing-key", FILA_DLQ);
        canal.queueDeclare(FILA_PEDIDOS, true, false, false, argumentos);
    }

    static String env(String nome, String padrao) {
        String valor = System.getenv(nome);
        return (valor == null || valor.isBlank()) ? padrao : valor;
    }
}
