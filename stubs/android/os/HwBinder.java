package android.os;
import java.util.NoSuchElementException;
public abstract class HwBinder implements IHwBinder {
    public static final IHwBinder getService(String iface, String name)
            throws RemoteException, NoSuchElementException { throw new RuntimeException("stub"); }
}
