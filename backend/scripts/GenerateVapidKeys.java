import java.security.KeyPairGenerator;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.util.Base64;

/** Ejecutar localmente con Java 25; guardar la clave privada en secretos del despliegue. */
class GenerateVapidKeys {
    public static void main(String[] args) throws Exception {
        var generator=KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        var pair=generator.generateKeyPair();
        var point=((ECPublicKey)pair.getPublic()).getW();
        byte[] publicKey=new byte[65];publicKey[0]=4;
        copy(point.getAffineX().toByteArray(), publicKey, 1);
        copy(point.getAffineY().toByteArray(), publicKey, 33);
        System.out.println("SGI_MONITOR_PUSH_VAPID_PUBLIC_KEY="+Base64.getUrlEncoder().withoutPadding().encodeToString(publicKey));
        System.out.println("SGI_MONITOR_PUSH_VAPID_PRIVATE_KEY_PKCS8="+Base64.getEncoder().encodeToString(pair.getPrivate().getEncoded()));
    }
    private static void copy(byte[] source,byte[] target,int offset) {
        int length=Math.min(32,source.length);
        System.arraycopy(source,source.length-length,target,offset+32-length,length);
    }
}
