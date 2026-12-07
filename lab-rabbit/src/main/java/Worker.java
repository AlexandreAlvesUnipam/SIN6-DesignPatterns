package br.unipam.lab;

import com.rabbitmq.client.Channel;
import com.rabbitmq.client.Connection;
import com.rabbitmq.client.DeliverCallback;

import java.nio.charset.StandardCharsets;

/**
 * O consumidor: retira os pedidos da fila e faz as etapas lentas
 * (pagamento, nota fiscal e e-mail), um de cada vez.
 *
 * Rode várias cópias para ver os consumidores dividindo o trabalho:
 *   docker compose up -d --scale worker=3
 */
public class Worker {

    public static void main(String[] args) throws Exception {
        String nome = "worker-" + Rabbit.env("HOSTNAME", String.valueOf(ProcessHandle.current().pid()));
        nome = nome.length() > 13 ? nome.substring(0, 13) : nome;

        Connection conexao = Rabbit.conectar(nome);
        Channel canal = conexao.createChannel();
        Rabbit.declararFilas(canal);

        // Pega UMA mensagem por vez: só recebe a próxima depois de confirmar a atual.
        // Assim, com vários workers, o trabalho é dividido de forma justa.
        canal.basicQos(1);

        final String eu = nome;
        DeliverCallback aoReceber = (consumerTag, entrega) -> {
            long tag = entrega.getEnvelope().getDeliveryTag();
            String corpo = new String(entrega.getBody(), StandardCharsets.UTF_8);
            Pedido p;
            try {
                p = Pedido.fromJson(corpo);
            } catch (RuntimeException e) {
                // Mensagem que não dá para ler: não adianta tentar de novo, vai para a DLQ
                canal.basicReject(tag, false);
                System.out.printf("[%s] mensagem inválida REJEITADA -> %s: %s%n", eu, Rabbit.FILA_DLQ, corpo);
                return;
            }
            long esperouNaFila = System.currentTimeMillis() - p.criadoEm();
            String reentrega = entrega.getEnvelope().isRedeliver() ? "  (REENTREGA: já foi entregue antes!)" : "";

            System.out.printf("[%s] recebeu pedido %d de %s (esperou %.1f s na fila)%s%n",
                    eu, p.id(), p.cliente(), esperouNaFila / 1000.0, reentrega);

            if (p.cliente().equals("DEFEITO")) {
                // Rejeita sem devolver para a fila: o RabbitMQ envia para a DLQ
                canal.basicReject(tag, false);
                System.out.printf("[%s] pedido %d REJEITADO -> enviado para a fila %s%n", eu, p.id(), Rabbit.FILA_DLQ);
                return;
            }

            long inicio = System.currentTimeMillis();
            Etapas.processar(p); // pagamento + nota fiscal + e-mail
            long ms = System.currentTimeMillis() - inicio;

            // Confirma (ack): só agora o RabbitMQ apaga a mensagem da fila
            canal.basicAck(tag, false);
            System.out.printf("[%s] pedido %d concluído em %.1f s (pago, nota emitida, e-mail enviado)%n",
                    eu, p.id(), ms / 1000.0);
        };

        // autoAck = false: a confirmação é manual, feita depois do processamento
        canal.basicConsume(Rabbit.FILA_PEDIDOS, false, aoReceber, consumerTag -> { });
        System.out.println("[" + nome + "] aguardando pedidos na fila \"" + Rabbit.FILA_PEDIDOS + "\"...");
    }
}
