package br.unipam.lab;

import com.rabbitmq.client.Channel;
import com.rabbitmq.client.Connection;
import com.rabbitmq.client.MessageProperties;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A "loja": uma API HTTP simples (sem frameworks) com dois jeitos de finalizar um pedido.
 *
 *   POST /pedidos/sincrono    faz TODAS as etapas antes de responder
 *   POST /pedidos/assincrono  salva o pedido, publica uma mensagem na fila e responde na hora
 *   POST /pedidos/lote        publica vários pedidos de uma vez (simula um pico)
 *   POST /pedidos/defeito     publica um pedido que o worker vai rejeitar (vai para a DLQ)
 *   GET  /                    página com os botões
 */
public class LojaApi {

    private static final String[] CLIENTES = { "Ana", "Bruno", "Carla", "Diego", "Elisa", "Fábio", "Gabi", "Hugo" };
    private static final AtomicInteger proximoId = new AtomicInteger(1);

    private static Channel canal;

    public static void main(String[] args) throws Exception {
        Connection conexao = Rabbit.conectar("loja-api");
        canal = conexao.createChannel();
        Rabbit.declararFilas(canal);

        HttpServer server = HttpServer.create(new InetSocketAddress(8080), 0);
        server.createContext("/", LojaApi::paginaInicial);
        server.createContext("/pedidos/sincrono", ex -> post(ex, LojaApi::sincrono));
        server.createContext("/pedidos/assincrono", ex -> post(ex, LojaApi::assincrono));
        server.createContext("/pedidos/lote", ex -> post(ex, LojaApi::lote));
        server.createContext("/pedidos/defeito", ex -> post(ex, LojaApi::defeito));
        server.setExecutor(Executors.newFixedThreadPool(20));
        server.start();
        System.out.println("Loja no ar: http://localhost:8080");
    }

    // ------------------------------------------------------------- os dois jeitos

    /** Síncrono: o usuário espera todas as etapas terminarem. */
    static String sincrono(HttpExchange ex) {
        long inicio = System.currentTimeMillis();
        Pedido p = novoPedido(null);
        Etapas.salvarPedido(p);
        Etapas.processar(p);            // pagamento + nota fiscal + e-mail, aqui mesmo
        long ms = System.currentTimeMillis() - inicio;
        System.out.println("[SÍNCRONO]   pedido " + p.id() + " concluído em " + ms + " ms");
        return resposta(p.id(), "sincrono", ms, "Pedido concluído: pago, com nota e e-mail enviados.");
    }

    /** Assíncrono: salva, deixa uma mensagem na fila e responde. O worker faz o resto. */
    static String assincrono(HttpExchange ex) throws IOException {
        long inicio = System.currentTimeMillis();
        Pedido p = novoPedido(null);
        Etapas.salvarPedido(p);
        publicar(p);                    // só isso: o processamento fica para o worker
        long ms = System.currentTimeMillis() - inicio;
        System.out.println("[ASSÍNCRONO] pedido " + p.id() + " publicado na fila em " + ms + " ms");
        return resposta(p.id(), "assincrono", ms, "Pedido recebido! Pagamento, nota e e-mail serão processados em segundo plano.");
    }

    /** Pico de pedidos: publica vários de uma vez. */
    static String lote(HttpExchange ex) throws IOException {
        int quantidade = parametroInt(ex, "quantidade", 20);
        long inicio = System.currentTimeMillis();
        int primeiro = 0;
        for (int i = 0; i < quantidade; i++) {
            Pedido p = novoPedido(null);
            if (i == 0) primeiro = p.id();
            publicar(p);
        }
        long ms = System.currentTimeMillis() - inicio;
        System.out.println("[LOTE]       " + quantidade + " pedidos publicados em " + ms + " ms");
        return resposta(primeiro, "lote", ms, quantidade + " pedidos publicados na fila.");
    }

    /** Um pedido com defeito: o worker vai rejeitá-lo e ele irá para a DLQ. */
    static String defeito(HttpExchange ex) throws IOException {
        long inicio = System.currentTimeMillis();
        Pedido p = novoPedido("DEFEITO");
        publicar(p);
        long ms = System.currentTimeMillis() - inicio;
        System.out.println("[DEFEITO]    pedido " + p.id() + " publicado (será rejeitado pelo worker)");
        return resposta(p.id(), "defeito", ms, "Pedido com defeito publicado. Veja a fila pedidos.dlq no painel.");
    }

    // ------------------------------------------------------------- RabbitMQ

    /**
     * Publica o pedido na fila "pedidos".
     * Exchange "" (padrão) + routing key = nome da fila: a mensagem vai direto para a fila.
     * PERSISTENT_TEXT_PLAIN: a mensagem é gravada em disco e sobrevive a um reinício.
     * O canal não deve ser usado por várias threads ao mesmo tempo, por isso o synchronized.
     */
    static synchronized void publicar(Pedido p) throws IOException {
        canal.basicPublish("", Rabbit.FILA_PEDIDOS, MessageProperties.PERSISTENT_TEXT_PLAIN,
                p.toJson().getBytes(StandardCharsets.UTF_8));
    }

    // ------------------------------------------------------------- HTTP (detalhes)

    interface Acao { String executar(HttpExchange ex) throws IOException; }

    static Pedido novoPedido(String cliente) {
        int id = proximoId.getAndIncrement();
        String nome = cliente != null ? cliente : CLIENTES[id % CLIENTES.length];
        double valor = 50 + (id * 37 % 450);
        return new Pedido(id, nome, valor, System.currentTimeMillis());
    }

    static String resposta(int pedido, String modo, long ms, String mensagem) {
        return String.format("{\"pedido\": %d, \"modo\": \"%s\", \"tempoMs\": %d, \"mensagem\": \"%s\"}",
                pedido, modo, ms, mensagem);
    }

    static int parametroInt(HttpExchange ex, String nome, int padrao) {
        String query = ex.getRequestURI().getQuery();
        if (query == null) return padrao;
        for (String par : query.split("&")) {
            String[] kv = par.split("=", 2);
            if (kv.length == 2 && kv[0].equals(nome)) {
                try {
                    return Math.max(1, Math.min(500, Integer.parseInt(kv[1])));
                } catch (NumberFormatException e) {
                    return padrao;
                }
            }
        }
        return padrao;
    }

    static void post(HttpExchange ex, Acao acao) throws IOException {
        try {
            if (!"POST".equalsIgnoreCase(ex.getRequestMethod())) {
                enviar(ex, 405, "application/json", "{\"erro\": \"Use POST\"}");
                return;
            }
            enviar(ex, 200, "application/json", acao.executar(ex));
        } catch (Exception e) {
            e.printStackTrace();
            enviar(ex, 500, "application/json", "{\"erro\": \"" + e.getClass().getSimpleName() + "\"}");
        }
    }

    static void paginaInicial(HttpExchange ex) throws IOException {
        if (!ex.getRequestURI().getPath().equals("/")) {
            enviar(ex, 404, "text/plain; charset=utf-8", "Não encontrado");
            return;
        }
        try (InputStream in = LojaApi.class.getResourceAsStream("/public/index.html")) {
            enviar(ex, 200, "text/html; charset=utf-8", new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    static void enviar(HttpExchange ex, int status, String tipo, String corpo) throws IOException {
        byte[] bytes = corpo.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", tipo.contains("charset") ? tipo : tipo + "; charset=utf-8");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(bytes);
        }
    }
}
