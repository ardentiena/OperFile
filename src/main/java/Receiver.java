import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

public class Receiver {
    public static void main(String[] args) throws IOException {
        Path folder = Files.createDirectories(Paths.get("Received"));

        try(ServerSocket serverSocket = new ServerSocket(5050, 50, InetAddress.getLoopbackAddress())){
            System.out.println("Listening on port 5050");
            while(true){
                try (Socket socket = serverSocket.accept()){
                    socket.setSoTimeout(30_000);
                    DataInputStream dataInputStream = new DataInputStream(socket.getInputStream());
                    DataOutputStream dataOutputStream = new DataOutputStream(socket.getOutputStream());

                    Path saved = Protocol.receiveFile(dataInputStream, folder);
                    dataOutputStream.writeBoolean(true);
                    System.out.println("Saved: " + saved);
                } catch (Exception e) {
                    System.out.println("Transfer failed: " + e);
                }
            }
        }
    }
}
