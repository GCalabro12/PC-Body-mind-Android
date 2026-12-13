package club.practicaintegral.pasos;

import android.app.Activity;
import android.os.Bundle;
import android.widget.TextView;

/** Explica para qué pide Amable PC los pasos a Health Connect. */
public class RationaleActivity extends Activity {
    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        TextView t = new TextView(this);
        int p = (int) (24 * getResources().getDisplayMetrics().density);
        t.setPadding(p, p, p, p);
        t.setTextSize(17);
        t.setText("Amable PC solo lee tus pasos de hoy (los que apunta Samsung Health) para enseñarlos "
                + "al lado de los que cuenta la app y que puedas compararlos.\n\n"
                + "No escribe nada en Health Connect. La cifra se ve en tu móvil y, si lo conectas, "
                + "en la pantalla de tu ordenador.");
        setContentView(t);
    }
}
