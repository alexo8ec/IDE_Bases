package com.nexodb.android;

import java.sql.*;

public final class JdbcCompat {
    private JdbcCompat(){}
    public static void setSchema(Connection connection,String name)throws SQLException{
        if(connection instanceof com.nexodb.db.ManagedConnection.SchemaAccess access){access.setSchema(name);return;}
        throw new SQLFeatureNotSupportedException("La conexión no admite seleccionar un esquema.");
    }
    public static String schema(Connection connection)throws SQLException{
        try{return (String)connection.getClass().getMethod("getSchema").invoke(connection);}catch(ReflectiveOperationException ignored){
            if(connection.getMetaData().getDatabaseProductName().toLowerCase(java.util.Locale.ROOT).contains("postgres"))try(Statement s=connection.createStatement();ResultSet r=s.executeQuery("SELECT current_schema()")){return r.next()?r.getString(1):null;}
            return null;
        }
    }
}
