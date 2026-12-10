package helix;

import java.nio.file.Path;

public final class RestoreDemo {
    private RestoreDemo() {}

    public static void main(String[] args) {
        Path data = Path.of(args.length > 0 ? args[0] : "data");
        FileStore store = new FileStore(data);
        System.out.println(Seeder.restore(store));
    }
}
