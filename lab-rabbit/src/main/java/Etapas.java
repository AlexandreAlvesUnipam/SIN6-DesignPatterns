package br.unipam.lab;

/**
 * Simula as etapas de um pedido, com os mesmos tempos da aula.
 * Em um sistema real, cada uma seria uma chamada a outro serviço.
 */
public final class Etapas {

    private Etapas() { }

    public static void salvarPedido(Pedido p) { esperar(50); }       // banco de dados
    public static void cobrarPagamento(Pedido p) { esperar(800); }   // serviço de pagamentos
    public static void emitirNotaFiscal(Pedido p) { esperar(1200); } // serviço de nota fiscal
    public static void enviarEmail(Pedido p) { esperar(600); }       // serviço de e-mail

    /** As três etapas lentas, que o usuário não precisa esperar. */
    public static void processar(Pedido p) {
        cobrarPagamento(p);
        emitirNotaFiscal(p);
        enviarEmail(p);
    }

    private static void esperar(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
