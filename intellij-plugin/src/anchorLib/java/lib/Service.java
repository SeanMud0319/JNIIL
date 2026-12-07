package lib;
public class Service {
    private int count;
    public void run(String name) {
        System.out.println(name);
        count++;
        System.out.println("done");
        Util.check(name);
    }
}
