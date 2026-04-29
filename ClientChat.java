import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.Socket;
import java.util.Scanner;

public class ClientChat {
    private static final String KEY_PREFIX = "__KEYWORD__:";

    public static void main(String[] args) {
        if (args.length < 3) {
            System.out.println("Uso: java ClientChat <host> <puerto> <palabraClaveCliente>");
            return;
        }

        final String host = args[0];

        final int puerto;
        try {
            puerto = Integer.parseInt(args[1]);
        } catch (NumberFormatException e) {
            System.out.println("> Error: el puerto debe ser numerico.");
            return;
        }

        final String palabraClaveCliente = args[2];

        System.out.println("HOST: " + host);
        System.out.println("PORT_SERVIDOR: " + puerto);
        System.out.println("PARAULA_CLAU_CLIENT: \"" + palabraClaveCliente + "\"");
        System.out.println();

        try (Socket socket = new Socket(host, puerto);
             BufferedReader entrada = new BufferedReader(new InputStreamReader(socket.getInputStream()));
             BufferedWriter salida = new BufferedWriter(new OutputStreamWriter(socket.getOutputStream()));
             Scanner scanner = new Scanner(System.in)) {

            System.out.println("> Iniciando cliente... OK");
            System.out.println("> Conexion con servidor establecida... OK");

            salida.write(KEY_PREFIX + palabraClaveCliente);
            salida.newLine();
            salida.flush();
            System.out.println("> Palabra clave del cliente enviada... OK");

            String mensajeClaveServidor = entrada.readLine();
            if (mensajeClaveServidor == null || !mensajeClaveServidor.startsWith(KEY_PREFIX)) {
                System.out.println("> Error protocolo: no se recibio palabra clave del servidor.");
                return;
            }
            String palabraClaveServidor = mensajeClaveServidor.substring(KEY_PREFIX.length());
            System.out.println("> Palabra clave del servidor recibida... OK");

            System.out.println("> Iniciando chat... OK");

            boolean terminar = false;
            while (!terminar) {
                System.out.print("Cliente escribe mensaje: ");
                String mensajeCliente = scanner.nextLine();

                salida.write(mensajeCliente);
                salida.newLine();
                salida.flush();
                System.out.println("> Enviando mensaje... OK");

                // Regla exacta: si el cliente usa su palabra clave, se cierra solo su chat.
                if (contienePalabra(mensajeCliente, palabraClaveCliente)) {
                    System.out.println("> Palabra de cierre propia del cliente detectada... OK");
                    break;
                }

                String respuestaServidor = entrada.readLine();
                if (respuestaServidor == null) {
                    System.out.println("> Servidor desconectado... OK");
                    break;
                }

                System.out.println("#Rebut del servidor: " + respuestaServidor);

                // Si el servidor usa su palabra, cierra todo; si usa la de este cliente, cierra este chat.
                if (contienePalabra(respuestaServidor, palabraClaveServidor)) {
                    System.out.println("> El servidor uso su palabra de cierre... OK");
                    terminar = true;
                } else if (contienePalabra(respuestaServidor, palabraClaveCliente)) {
                    System.out.println("> El servidor uso la palabra de cierre de este cliente... OK");
                    terminar = true;
                }
            }

            System.out.println("> Cerrando chat... OK");
            System.out.println("> Cerrando cliente... OK");
            System.out.println("> Adios");
        } catch (IOException e) {
            System.out.println("> Error cliente: " + e.getMessage());
        }
    }

    private static boolean contienePalabra(String texto, String palabra) {
        String normalizado = texto.toLowerCase();
        return normalizado.contains(palabra.toLowerCase());
    }
}
