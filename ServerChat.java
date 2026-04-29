import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.ServerSocket;
import java.net.SocketException;
import java.net.Socket;
import java.util.Map;
import java.util.Scanner;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

public class ServerChat {
    private static final String KEY_PREFIX = "__KEYWORD__:";

    private static final BlockingQueue<IncomingMessage> COLA_MENSAJES = new LinkedBlockingQueue<>();
    private static final Map<Integer, ClientSession> CLIENTES_ACTIVOS = new ConcurrentHashMap<>();
    private static final AtomicInteger SIGUIENTE_ID = new AtomicInteger(1);
    private static final AtomicBoolean SERVIDOR_ACTIVO = new AtomicBoolean(true);
    private static final AtomicBoolean HUBO_CLIENTES = new AtomicBoolean(false);

    private static volatile String palabraClaveServidor;
    private static volatile int maxClientes;
    private static volatile ServerSocket serverSocketGlobal;

    public static void main(String[] args) {
        if (args.length < 3) {
            System.out.println("Uso: java ServerChat <puerto> <palabraClaveServidor> <maxClientes>");
            return;
        }

        final int puerto;
        try {
            puerto = Integer.parseInt(args[0]);
        } catch (NumberFormatException e) {
            System.out.println("> Error: el puerto debe ser numerico.");
            return;
        }

        final int maximoClientes;
        try {
            maximoClientes = Integer.parseInt(args[2]);
        } catch (NumberFormatException e) {
            System.out.println("> Error: maxClientes debe ser numerico.");
            return;
        }

        if (maximoClientes <= 0) {
            System.out.println("> Error: maxClientes debe ser mayor que 0.");
            return;
        }

        palabraClaveServidor = args[1];
        maxClientes = maximoClientes;

        System.out.println("PORT_SERVIDOR: " + puerto);
        System.out.println("PARAULA_CLAU_SERVIDOR: \"" + palabraClaveServidor + "\"");
        System.out.println("MAX_CLIENTES: " + maxClientes);
        System.out.println();

        try (ServerSocket serverSocket = new ServerSocket(puerto);
             Scanner scanner = new Scanner(System.in)) {

            serverSocketGlobal = serverSocket;

            System.out.println("> Iniciando servidor... OK");
            System.out.println("> Servidor escuchando en puerto " + puerto + "... OK");

            Thread hiloAceptacion = new Thread(() -> bucleAceptacion(serverSocket), "accept-thread");
            Thread hiloDespachador = new Thread(() -> bucleDespachador(scanner), "dispatcher-thread");

            hiloAceptacion.start();
            hiloDespachador.start();

            hiloAceptacion.join();
            SERVIDOR_ACTIVO.set(false);
            hiloDespachador.join();

            cerrarTodosLosClientes("Cierre final de servidor");

            System.out.println("> Cerrando servidor... OK");
            System.out.println("> Adios");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            System.out.println("> Error servidor: hilo interrumpido.");
        } catch (IOException e) {
            System.out.println("> Error servidor: " + e.getMessage());
        }
    }

    private static void bucleAceptacion(ServerSocket serverSocket) {
        while (SERVIDOR_ACTIVO.get()) {
            try {
                Socket socket = serverSocket.accept();

                if (!SERVIDOR_ACTIVO.get()) {
                    cerrarSilencioso(socket);
                    break;
                }

                if (CLIENTES_ACTIVOS.size() >= maxClientes) {
                    System.out.println("> Conexion rechazada: maximo de clientes alcanzado... OK");
                    cerrarSilencioso(socket);
                    continue;
                }

                aceptarCliente(socket);
            } catch (SocketException e) {
                if (SERVIDOR_ACTIVO.get()) {
                    System.out.println("> Error servidor (aceptacion): " + e.getMessage());
                }
                break;
            } catch (IOException e) {
                if (SERVIDOR_ACTIVO.get()) {
                    System.out.println("> Error servidor (aceptacion): " + e.getMessage());
                }
            }
        }
    }

    private static void aceptarCliente(Socket socket) {
        try {
            BufferedReader entrada = new BufferedReader(new InputStreamReader(socket.getInputStream()));
            BufferedWriter salida = new BufferedWriter(new OutputStreamWriter(socket.getOutputStream()));

            String mensajeClaveCliente = entrada.readLine();
            if (mensajeClaveCliente == null || !mensajeClaveCliente.startsWith(KEY_PREFIX)) {
                System.out.println("> Error protocolo: no se recibio palabra clave del cliente.");
                cerrarSilencioso(socket);
                return;
            }

            String palabraClaveCliente = mensajeClaveCliente.substring(KEY_PREFIX.length());

            salida.write(KEY_PREFIX + palabraClaveServidor);
            salida.newLine();
            salida.flush();

            int clientId = SIGUIENTE_ID.getAndIncrement();
            ClientSession session = new ClientSession(clientId, socket, entrada, salida, palabraClaveCliente);
            CLIENTES_ACTIVOS.put(clientId, session);
            HUBO_CLIENTES.set(true);

            System.out.println("> Conexion cliente [" + clientId + "] aceptada... OK");
            System.out.println("> Palabra clave del cliente [" + clientId + "] recibida... OK");
            System.out.println("> Palabra clave del servidor enviada a cliente [" + clientId + "]... OK");

            Thread hiloLector = new Thread(() -> bucleLectorCliente(session), "reader-" + clientId);
            session.hiloLector = hiloLector;
            hiloLector.start();
        } catch (IOException e) {
            System.out.println("> Error aceptando cliente: " + e.getMessage());
            cerrarSilencioso(socket);
        }
    }

    private static void bucleLectorCliente(ClientSession session) {
        try {
            while (SERVIDOR_ACTIVO.get() && session.activo.get()) {
                String mensajeCliente = session.entrada.readLine();
                if (mensajeCliente == null) {
                    System.out.println("> Cliente [" + session.id + "] desconectado... OK");
                    cerrarCliente(session.id, "Desconexion del cliente");
                    return;
                }

                COLA_MENSAJES.put(new IncomingMessage(session.id, mensajeCliente));
            }
        } catch (IOException e) {
            if (session.activo.get()) {
                System.out.println("> Error lectura cliente [" + session.id + "]: " + e.getMessage());
            }
            cerrarCliente(session.id, "Error de lectura");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void bucleDespachador(Scanner scanner) {
        System.out.println("> Iniciando chat... OK");

        while (SERVIDOR_ACTIVO.get() || !COLA_MENSAJES.isEmpty()) {
            try {
                IncomingMessage incoming = COLA_MENSAJES.poll(500, TimeUnit.MILLISECONDS);
                if (incoming == null) {
                    continue;
                }

                ClientSession session = CLIENTES_ACTIVOS.get(incoming.clientId);
                if (session == null || !session.activo.get()) {
                    continue;
                }

                String mensajeCliente = incoming.texto;
                System.out.println("#Rebut del client [" + session.id + "]: " + mensajeCliente);

                if (contienePalabra(mensajeCliente, session.palabraClaveCliente)) {
                    System.out.println("> Cliente [" + session.id + "] uso su palabra de cierre... OK");
                    cerrarCliente(session.id, "Cierre por palabra clave propia del cliente");
                    continue;
                }

                System.out.print("Servidor responde a cliente [" + session.id + "]: ");
                String respuestaServidor;
                try {
                    respuestaServidor = scanner.nextLine();
                } catch (Exception e) {
                    System.out.println("> Entrada de servidor cerrada. Apagando servidor... OK");
                    apagarServidor();
                    break;
                }

                if (!enviarAlCliente(session, respuestaServidor)) {
                    cerrarCliente(session.id, "Error enviando respuesta");
                    continue;
                }
                System.out.println("> Enviando mensaje al cliente [" + session.id + "]... OK");

                boolean contieneClaveServidor = contienePalabra(respuestaServidor, palabraClaveServidor);
                boolean contieneClaveClienteObjetivo = contienePalabra(respuestaServidor, session.palabraClaveCliente);

                if (contieneClaveServidor) {
                    System.out.println("> Servidor uso su palabra clave. Cerrando todos los chats... OK");
                    cerrarTodosLosClientes("Cierre global por palabra clave del servidor");
                    apagarServidor();
                    break;
                }

                if (contieneClaveClienteObjetivo) {
                    System.out.println("> Servidor uso la palabra clave del cliente [" + session.id + "]... OK");
                    cerrarCliente(session.id, "Cierre por palabra clave enviada por servidor");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }

        System.out.println("> Cerrando chat... OK");
    }

    private static boolean enviarAlCliente(ClientSession session, String mensaje) {
        if (!session.activo.get()) {
            return false;
        }

        try {
            session.salida.write(mensaje);
            session.salida.newLine();
            session.salida.flush();
            return true;
        } catch (IOException e) {
            System.out.println("> Error enviando a cliente [" + session.id + "]: " + e.getMessage());
            return false;
        }
    }

    private static void cerrarCliente(int clientId, String motivo) {
        ClientSession session = CLIENTES_ACTIVOS.remove(clientId);
        if (session == null) {
            return;
        }

        if (!session.activo.compareAndSet(true, false)) {
            return;
        }

        cerrarSilencioso(session.socket);
        System.out.println("> Cerrando cliente [" + clientId + "]... OK (" + motivo + ")");
        comprobarAutoApagado();
    }

    private static void cerrarTodosLosClientes(String motivo) {
        for (Integer clientId : CLIENTES_ACTIVOS.keySet()) {
            cerrarCliente(clientId, motivo);
        }
    }

    private static void comprobarAutoApagado() {
        if (HUBO_CLIENTES.get() && CLIENTES_ACTIVOS.isEmpty() && SERVIDOR_ACTIVO.get()) {
            System.out.println("> No hay clientes activos. Apagado automatico del servidor... OK");
            apagarServidor();
        }
    }

    private static void apagarServidor() {
        if (SERVIDOR_ACTIVO.compareAndSet(true, false)) {
            cerrarSilencioso(serverSocketGlobal);
        }
    }

    private static boolean contienePalabra(String texto, String palabra) {
        return texto.toLowerCase().contains(palabra.toLowerCase());
    }

    private static void cerrarSilencioso(Socket socket) {
        if (socket == null) {
            return;
        }
        try {
            socket.close();
        } catch (IOException ignored) {
        }
    }

    private static void cerrarSilencioso(ServerSocket socket) {
        if (socket == null) {
            return;
        }
        try {
            socket.close();
        } catch (IOException ignored) {
        }
    }

    private static class IncomingMessage {
        private final int clientId;
        private final String texto;

        private IncomingMessage(int clientId, String texto) {
            this.clientId = clientId;
            this.texto = texto;
        }
    }

    private static class ClientSession {
        private final int id;
        private final Socket socket;
        private final BufferedReader entrada;
        private final BufferedWriter salida;
        private final String palabraClaveCliente;
        private final AtomicBoolean activo = new AtomicBoolean(true);
        private Thread hiloLector;

        private ClientSession(int id, Socket socket, BufferedReader entrada, BufferedWriter salida,
                              String palabraClaveCliente) {
            this.id = id;
            this.socket = socket;
            this.entrada = entrada;
            this.salida = salida;
            this.palabraClaveCliente = palabraClaveCliente;
        }
    }
}
