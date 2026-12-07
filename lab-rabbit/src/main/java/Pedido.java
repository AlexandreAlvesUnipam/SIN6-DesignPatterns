package br.unipam.lab;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Um pedido da loja. Ele viaja pela fila como texto JSON.
 * (Em projetos reais usaríamos uma biblioteca como Jackson; aqui o JSON é
 * montado à mão para o laboratório ter uma única dependência.)
 */
public record Pedido(int id, String cliente, double valor, long criadoEm) {

    public String toJson() {
        return String.format(java.util.Locale.ROOT,
                "{\"id\": %d, \"cliente\": \"%s\", \"valor\": %.2f, \"criadoEm\": %d}",
                id, cliente, valor, criadoEm);
    }

    public static Pedido fromJson(String json) {
        return new Pedido(
                Integer.parseInt(campo(json, "id")),
                campo(json, "cliente"),
                Double.parseDouble(campo(json, "valor")),
                json.contains("\"criadoEm\"") ? Long.parseLong(campo(json, "criadoEm")) : System.currentTimeMillis());
    }

    private static String campo(String json, String nome) {
        Matcher m = Pattern.compile("\"" + nome + "\"\\s*:\\s*\"?([^\",}]*)\"?").matcher(json);
        if (!m.find()) {
            throw new IllegalArgumentException("Campo \"" + nome + "\" não encontrado em: " + json);
        }
        return m.group(1).trim();
    }
}
