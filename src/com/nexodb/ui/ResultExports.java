package com.nexodb.ui;

import com.nexodb.db.QueryResult;
import com.nexodb.util.DataExporter;
import javax.swing.*;
import java.awt.Component;
import java.util.function.*;
import static com.nexodb.util.I18n.tr;

/** Export the exact loaded snapshot; never re-executes the source query. */
final class ResultExports {
    private ResultExports(){}
    static JButton button(Component owner,String name,Consumer<DataExporter.Format> action){
        JButton button=UiLanguage.button("Exportar…");button.setIcon(IconFactory.of(IconFactory.Kind.EXPORT,16));button.setName("result-export");
        button.addActionListener(e->{JPopupMenu menu=new JPopupMenu();for(var format:DataExporter.Format.values()){JMenuItem item=new JMenuItem(format.toString()+"…");item.addActionListener(a->action.accept(format));menu.add(item);}menu.show(button,0,button.getHeight());});return button;
    }
    static JButton button(Component owner,Supplier<QueryResult> result,String name,Consumer<String> status){
        return button(owner,name,format->write(owner,result.get(),name,format,status));
    }
    static void write(Component owner,QueryResult result,String name,DataExporter.Format format,Consumer<String> status){
        if(!result.hasRows())return;var request=ExportChooser.choose(owner,name,format);if(request==null)return;
        new SwingWorker<Void,Void>(){protected Void doInBackground()throws Exception{DataExporter.write(result,request.path(),request.format(),name);return null;}protected void done(){try{get();status.accept(tr("Datos exportados: ")+request.path());}catch(Exception error){Throwable cause=error.getCause()==null?error:error.getCause();JOptionPane.showMessageDialog(DialogPosition.owner(owner),cause.getMessage(),tr("Exportar datos"),JOptionPane.ERROR_MESSAGE);}}}.execute();
    }
}
