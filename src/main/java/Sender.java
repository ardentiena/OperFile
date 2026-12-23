import java.io.*;
import java.net.Socket;
import java.nio.file.Paths;

public class Sender {
    public static void main(String[] args) throws IOException {
        try(Socket socket = new Socket(args[0], 5050)) {
            DataOutputStream out = new DataOutputStream(socket.getOutputStream());
            DataInputStream in = new DataInputStream(socket.getInputStream());

            Protocol.sendFile(Paths.get(args[1]), out);
            if(in.readBoolean()) System.out.println("Delivered");
        }
    }
}
