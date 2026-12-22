package com.nexodb.util;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.List;
import java.util.zip.*;

/** Streaming Office Open XML workbook; text cells never become formulas. */
final class XlsxExporter {
    private static final String MAIN="http://schemas.openxmlformats.org/spreadsheetml/2006/main",REL="http://schemas.openxmlformats.org/officeDocument/2006/relationships";
    private static final int DATA_ROWS_PER_SHEET = 1_048_575;
    private XlsxExporter(){}static DataExporter.Target open(Path path)throws IOException{return new Workbook(path);}

    private static final class Workbook implements DataExporter.Target {
        private final ZipOutputStream zip;private BufferedWriter writer;private List<String> columns=List.of();private boolean started,finished,sheetOpen;private long rows;
        private int sheetCount, sheetRows;
        Workbook(Path path)throws IOException{
            zip=new ZipOutputStream(new BufferedOutputStream(Files.newOutputStream(path)),StandardCharsets.UTF_8);
            entry(zip,"_rels/.rels","<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\""+REL+"/officeDocument\" Target=\"xl/workbook.xml\"/></Relationships>");
            entry(zip,"xl/styles.xml","<styleSheet xmlns=\""+MAIN+"\"><fonts count=\"2\"><font><sz val=\"11\"/><name val=\"Calibri\"/></font><font><b/><sz val=\"11\"/><name val=\"Calibri\"/></font></fonts><fills count=\"2\"><fill><patternFill patternType=\"none\"/></fill><fill><patternFill patternType=\"gray125\"/></fill></fills><borders count=\"1\"><border><left/><right/><top/><bottom/><diagonal/></border></borders><cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs><cellXfs count=\"2\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\"/><xf numFmtId=\"0\" fontId=\"1\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyFont=\"1\"/></cellXfs><cellStyles count=\"1\"><cellStyle name=\"Normal\" xfId=\"0\" builtinId=\"0\"/></cellStyles></styleSheet>");
        }
        public void start(List<String> value)throws IOException{
            if(started)throw new IOException("La exportación ya fue iniciada.");
            if(value==null||value.isEmpty()||value.size()>16_384)throw new IOException("Excel admite entre 1 y 16.384 columnas.");
            for(String column:value)validate(column);
            columns=List.copyOf(value);started=true;
            openSheet();
        }
        private void openSheet()throws IOException{
            sheetCount++;sheetRows=0;
            zip.putNextEntry(new ZipEntry("xl/worksheets/sheet"+sheetCount+".xml"));
            sheetOpen=true;
            writer=new BufferedWriter(new OutputStreamWriter(zip,StandardCharsets.UTF_8));
            writer.write("<?xml version=\"1.0\" encoding=\"UTF-8\"?><worksheet xmlns=\""+MAIN+"\"><sheetViews><sheetView workbookViewId=\"0\"><pane ySplit=\"1\" topLeftCell=\"A2\" activePane=\"bottomLeft\" state=\"frozen\"/></sheetView></sheetViews><sheetData>");
            XlsxExporter.row(writer,1,columns,true);
        }
        private void closeSheet()throws IOException{
            writer.write("</sheetData><autoFilter ref=\"A1:"+column(columns.size()-1)+(sheetRows+1)+"\"/></worksheet>");
            writer.flush();zip.closeEntry();sheetOpen=false;writer=null;
        }
        public void row(List<?> values)throws IOException{
            if(!started||finished)throw new IOException("La exportación no está abierta.");
            if(values.size()!=columns.size())throw new IOException("La fila no coincide con las columnas del resultado.");
            for(Object value:values)if(value!=null)validate(value.toString());
            if(sheetRows==DATA_ROWS_PER_SHEET){closeSheet();openSheet();}
            XlsxExporter.row(writer,sheetRows+2,values,false);
            sheetRows++;rows++;
        }
        public void finish()throws IOException{
            if(!started)throw new IOException("La fuente no inició la exportación con sus columnas.");
            if(finished)return;
            closeSheet();
            StringBuilder types=new StringBuilder("<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"><Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default Extension=\"xml\" ContentType=\"application/xml\"/><Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/><Override PartName=\"/xl/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml\"/>");
            StringBuilder workbook=new StringBuilder("<workbook xmlns=\""+MAIN+"\" xmlns:r=\""+REL+"\"><sheets>");
            StringBuilder relations=new StringBuilder("<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">");
            for(int sheet=1;sheet<=sheetCount;sheet++){
                String name=sheet==1?"Resultado":"Resultado "+sheet;
                types.append("<Override PartName=\"/xl/worksheets/sheet").append(sheet).append(".xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>");
                workbook.append("<sheet name=\"").append(name).append("\" sheetId=\"").append(sheet).append("\" r:id=\"rId").append(sheet).append("\"/>");
                relations.append("<Relationship Id=\"rId").append(sheet).append("\" Type=\"").append(REL).append("/worksheet\" Target=\"worksheets/sheet").append(sheet).append(".xml\"/>");
            }
            relations.append("<Relationship Id=\"rId").append(sheetCount+1).append("\" Type=\"").append(REL).append("/styles\" Target=\"styles.xml\"/>");
            entry(zip,"[Content_Types].xml",types.append("</Types>").toString());
            entry(zip,"xl/workbook.xml",workbook.append("</sheets></workbook>").toString());
            entry(zip,"xl/_rels/workbook.xml.rels",relations.append("</Relationships>").toString());
            finished=true;
        }
        public long rowCount(){return rows;}public void close()throws IOException{try{if(writer!=null)writer.flush();if(sheetOpen)zip.closeEntry();}finally{zip.close();}}
    }
    private static void validate(String value)throws IOException{if(value.length()>32_767)throw new IOException("Una celda supera el límite de Excel de 32.767 caracteres. Exporta a CSV para conservar el texto completo.");}
    private static void entry(ZipOutputStream zip,String name,String xml)throws IOException{zip.putNextEntry(new ZipEntry(name));zip.write(("<?xml version=\"1.0\" encoding=\"UTF-8\"?>"+xml).getBytes(StandardCharsets.UTF_8));zip.closeEntry();}
    private static void row(Writer writer,int index,List<?> values,boolean header)throws IOException{writer.write("<row r=\""+index+"\">");for(int i=0;i<values.size();i++){Object value=values.get(i);if(value==null)continue;String ref=column(i)+index,text=value.toString();writer.write("<c r=\""+ref+"\""+(header?" s=\"1\"":""));if(!header&&value instanceof Boolean bool)writer.write(" t=\"b\"><v>"+(bool?"1":"0")+"</v></c>");else if(!header&&numeric(value))writer.write("><v>"+text+"</v></c>");else writer.write(" t=\"inlineStr\"><is><t xml:space=\"preserve\">"+text(text)+"</t></is></c>");}writer.write("</row>");}
    private static boolean numeric(Object value){if(!(value instanceof Number))return false;try{var number=new java.math.BigDecimal(value.toString());double approximate=number.doubleValue();return number.precision()<=15&&Double.isFinite(approximate)&&(approximate!=0||number.signum()==0);}catch(NumberFormatException invalid){return false;}}
    private static String column(int index){StringBuilder result=new StringBuilder();for(int n=index+1;n>0;n=(n-1)/26)result.append((char)('A'+(n-1)%26));return result.reverse().toString();}
    private static String text(String value){value=value.replaceAll("_(?=[xX][0-9a-fA-F]{4}_)","_x005F_");StringBuilder out=new StringBuilder();for(int i=0;i<value.length();){int c=value.codePointAt(i);i+=Character.charCount(c);switch(c){case '&'->out.append("&amp;");case '<'->out.append("&lt;");case '>'->out.append("&gt;");case '\r'->out.append("&#13;");default->{if((c<32&&c!='\n'&&c!='\t')||c==0xFFFE||c==0xFFFF||c>=0xD800&&c<=0xDFFF)out.append(String.format(java.util.Locale.ROOT,"_x%04X_",c));else out.appendCodePoint(c);}}}return out.toString();}
}
