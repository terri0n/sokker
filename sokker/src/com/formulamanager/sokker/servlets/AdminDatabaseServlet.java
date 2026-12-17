package com.formulamanager.sokker.servlets;

import java.io.IOException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.*;
import java.util.*;
import javax.servlet.ServletException;
import javax.servlet.http.*;
import com.formulamanager.sokker.auxiliares.SERVLET_ASISTENTE;
import com.formulamanager.sokker.persistence.SqliteDatabase;
import com.formulamanager.sokker.persistence.SqlitePersistence;

public class AdminDatabaseServlet extends SERVLET_ASISTENTE {
    private static final long serialVersionUID = 1L;
    private static final String CSRF = AdminDatabaseServlet.class.getName() + ".csrf";
    private static final int PAGE_SIZE = 100, SQL_MAX_ROWS = 500;

    @Override protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
        HttpSession session=req.getSession(false);
        if (session == null || session.getAttribute("usuario") == null) {
            resp.sendRedirect(req.getContextPath() + "/asistente?error=1&mensaje=session_expired");
            return;
        }
        if (session.getAttribute("admin") == null) {
            resp.sendError(HttpServletResponse.SC_FORBIDDEN);
            return;
        }
        if(session.getAttribute(CSRF)==null) {
            byte[] bytes=new byte[32]; new SecureRandom().nextBytes(bytes);
            StringBuilder token=new StringBuilder(64);
            for(byte b:bytes) token.append(String.format("%02x",b&255));
            session.setAttribute(CSRF,token.toString());
        }
        req.setAttribute("adminDatabaseCsrf",session.getAttribute(CSRF));
        req.getRequestDispatcher("/WEB-INF/jsp/admin/database.jsp").forward(req,resp);
    }

    @Override protected void execute(HttpServletRequest req,HttpServletResponse resp) throws ServletException,IOException {
        req.setCharacterEncoding("UTF-8"); resp.setCharacterEncoding("UTF-8"); resp.setContentType("application/json;charset=UTF-8");
        HttpSession session=req.getSession(false);
        if(session==null || session.getAttribute("usuario")==null){
            resp.sendError(HttpServletResponse.SC_UNAUTHORIZED,"Session expired");
            return;
        }
        if(session.getAttribute("admin")==null){
            resp.sendError(HttpServletResponse.SC_FORBIDDEN);
            return;
        }
        String expected=String.valueOf(session.getAttribute(CSRF)), supplied=req.getHeader("X-CSRF-Token");
        if(supplied==null||!MessageDigest.isEqual(expected.getBytes("UTF-8"),supplied.getBytes("UTF-8"))){resp.sendError(403,"Invalid CSRF token");return;}
        try {
            java.io.File file=SqlitePersistence.getAsistenteDatabaseFile();
            if(file==null) throw new IllegalStateException("Asistente SQLite is not initialized");
            SqliteDatabase db=new SqliteDatabase(file,true);
            String action=req.getParameter("action"), table=req.getParameter("table");
            if("tables".equals(action)) write(resp,tables(db));
            else if("browse".equals(action)) write(resp,browse(db,table,page(req.getParameter("page"))));
            else if("insert".equals(action)){int n=insert(db,table,req.getParameterValues("column"),req.getParameterValues("value"),req.getParameterValues("nullFlag"));audit(req,"Admin SQLite INSERT "+logValue(table)+" rows="+n);write(resp,changed("inserted",n));}
            else if("update".equals(action)){int n=update(db,table,req.getParameterValues("column"),req.getParameterValues("value"),req.getParameterValues("nullFlag"),req.getParameterValues("pk"),req.getParameterValues("old"));audit(req,"Admin SQLite UPDATE "+logValue(table)+" rows="+n);write(resp,changed("updated",n));}
            else if("delete".equals(action)){int n=delete(db,table,req.getParameterValues("pk"),req.getParameterValues("old"));audit(req,"Admin SQLite DELETE "+logValue(table)+" rows="+n);write(resp,changed("deleted",n));}
            else if("sqlCheck".equals(action)){write(resp,checkSql(req.getParameter("sql")));}
            else if("sql".equals(action)){String sql=req.getParameter("sql");Object out=runSql(db,sql);audit(req,"Admin SQLite SQL statements="+((Map<?,?>)out).get("statementCount"));write(resp,out);}
            else {resp.sendError(400,"Unknown action");}
        } catch(IllegalArgumentException e){resp.setStatus(400);write(resp,error(e.getMessage()));}
          catch(SQLException e){resp.setStatus(400);write(resp,error(e.getMessage()));}
          catch(Exception e){e.printStackTrace();resp.setStatus(500);write(resp,error("Database operation failed"));}
    }

    private void audit(HttpServletRequest request,String detail){try{_log(request,detail);}catch(IOException e){e.printStackTrace();}}
    private static int page(String s){try{return Math.max(0,Integer.parseInt(s));}catch(Exception e){return 0;}}
    private static String quote(String s){return "\"" + s.replace("\"", "\"\"") + "\"";}
    private static String logValue(String s){return s==null?"":s.replaceAll("[\\r\\n\\t]"," ");}
    private static Object tables(SqliteDatabase db)throws SQLException{
        List<Object> rows=new ArrayList<Object>();
        String sql="SELECT t.name,t.type,COALESCE(SUM(d.pgsize),0) AS size_bytes " +
                "FROM sqlite_master t " +
                "LEFT JOIN sqlite_master o ON o.name=t.name OR (o.type='index' AND o.tbl_name=t.name) " +
                "LEFT JOIN dbstat d ON d.name=o.name " +
                "WHERE t.type IN ('table','view') AND t.name NOT LIKE 'sqlite_%' " +
                "GROUP BY t.name,t.type ORDER BY t.type,t.name";
        try(Connection c=db.openConnection();PreparedStatement q=c.prepareStatement(sql);ResultSet r=q.executeQuery()){
            while(r.next()){
                Map<String,Object> m=new LinkedHashMap<String,Object>();
                m.put("name",r.getString("name"));
                m.put("type",r.getString("type"));
                m.put("sizeBytes",r.getLong("size_bytes"));
                rows.add(m);
            }
        }
        Map<String,Object> out=new LinkedHashMap<String,Object>();
        out.put("tables",rows);
        out.put("database",db.getDatabaseFile().getName());
        return out;
    }
    private static void requireTable(SqliteDatabase db,String table)throws SQLException{
        if(table==null||table.isEmpty())throw new IllegalArgumentException("Table is required");
        try(Connection c=db.openConnection();PreparedStatement q=c.prepareStatement("SELECT 1 FROM sqlite_master WHERE type IN ('table','view') AND name=? AND name NOT LIKE 'sqlite_%'")){
            q.setString(1,table);try(ResultSet r=q.executeQuery()){if(!r.next())throw new IllegalArgumentException("Unknown table: "+table);}
        }
    }
    private static List<Object> columns(SqliteDatabase db,String table)throws SQLException{
        List<Object> out=new ArrayList<Object>();
        try(Connection c=db.openConnection();Statement s=c.createStatement();ResultSet r=s.executeQuery("PRAGMA table_info("+quote(table)+")")){
            while(r.next()){Map<String,Object> m=new LinkedHashMap<String,Object>();m.put("name",r.getString("name"));m.put("type",r.getString("type"));m.put("notnull",r.getInt("notnull")!=0);m.put("default",r.getString("dflt_value"));m.put("pk",r.getInt("pk"));out.add(m);}
        }return out;
    }
    private static Object browse(SqliteDatabase db,String table,int page)throws SQLException{
        requireTable(db,table);List<Object> rows=new ArrayList<Object>();List<Object> cols=columns(db,table);
        try(Connection c=db.openConnection();PreparedStatement q=c.prepareStatement("SELECT * FROM "+quote(table)+" LIMIT ? OFFSET ?")){
            q.setInt(1,PAGE_SIZE);q.setInt(2,page*PAGE_SIZE);try(ResultSet r=q.executeQuery()){int n=r.getMetaData().getColumnCount();while(r.next()){List<Object> row=new ArrayList<Object>();for(int i=1;i<=n;i++)row.add(r.getObject(i));rows.add(row);}}
        }
        Map<String,Object> out=new LinkedHashMap<String,Object>();out.put("table",table);out.put("columns",cols);out.put("rows",rows);out.put("page",page);out.put("pageSize",PAGE_SIZE);out.put("hasMore",rows.size()==PAGE_SIZE);return out;
    }
    private static void validatePairs(String[] a,String[] b){if(a==null||b==null||a.length!=b.length)throw new IllegalArgumentException("Invalid column/value pairs");}
    private static void validateColumns(SqliteDatabase db,String table,String[] names)throws SQLException{
        List<String> valid=new ArrayList<String>();for(Object x:columns(db,table))valid.add(String.valueOf(((Map<?,?>)x).get("name")));
        for(String n:names)if(n==null||!valid.contains(n))throw new IllegalArgumentException("Unknown column: "+n);
    }
    private static int bind(PreparedStatement q,String[] values,int start)throws SQLException{int i=start;for(String v:values)q.setString(i++,v);return i;}
    private static int bind(PreparedStatement q,String[] values,String[] nullFlags,int start)throws SQLException{if(nullFlags==null||nullFlags.length!=values.length)throw new IllegalArgumentException("Invalid NULL flags");int i=start;for(int n=0;n<values.length;n++){if("1".equals(nullFlags[n]))q.setNull(i++,Types.NULL);else q.setString(i++,values[n]);}return i;}
    private static void where(StringBuilder s,String[] pk){for(int i=0;i<pk.length;i++){if(i>0)s.append(" AND ");s.append(quote(pk[i])).append(" IS ?");}}
    private static int insert(SqliteDatabase db,String t,String[] names,String[] values,String[] nullFlags)throws SQLException{
        requireTable(db,t);validatePairs(names,values);if(nullFlags==null||nullFlags.length!=values.length)throw new IllegalArgumentException("Invalid NULL flags");if(names.length==0)throw new IllegalArgumentException("Choose columns");validateColumns(db,t,names);
        StringBuilder s=new StringBuilder("INSERT INTO "+quote(t)+" (");for(int i=0;i<names.length;i++){if(i>0)s.append(',');s.append(quote(names[i]));}
        s.append(") VALUES (");for(int i=0;i<names.length;i++){if(i>0)s.append(',');s.append('?');}s.append(')');
        try(Connection c=db.openConnection();PreparedStatement q=c.prepareStatement(s.toString())){bind(q,values,nullFlags,1);return q.executeUpdate();}
    }
    private static int update(SqliteDatabase db,String t,String[] names,String[] values,String[] nullFlags,String[] pk,String[] old)throws SQLException{
        requireTable(db,t);validatePairs(names,values);if(nullFlags==null||nullFlags.length!=values.length)throw new IllegalArgumentException("Invalid NULL flags");validatePairs(pk,old);if(pk.length==0)throw new IllegalArgumentException("Table has no primary key");validateColumns(db,t,names);validateColumns(db,t,pk);
        StringBuilder s=new StringBuilder("UPDATE "+quote(t)+" SET ");for(int i=0;i<names.length;i++){if(i>0)s.append(',');s.append(quote(names[i])).append("=?");}s.append(" WHERE ");where(s,pk);
        try(Connection c=db.openConnection();PreparedStatement q=c.prepareStatement(s.toString())){int n=bind(q,values,nullFlags,1);bind(q,old,n);return q.executeUpdate();}
    }
    private static int delete(SqliteDatabase db,String t,String[] pk,String[] old)throws SQLException{
        requireTable(db,t);validatePairs(pk,old);if(pk.length==0)throw new IllegalArgumentException("Table has no primary key");validateColumns(db,t,pk);
        StringBuilder s=new StringBuilder("DELETE FROM "+quote(t)+" WHERE ");where(s,pk);
        try(Connection c=db.openConnection();PreparedStatement q=c.prepareStatement(s.toString())){bind(q,old,1);return q.executeUpdate();}
    }
    private static Object checkSql(String sql){
        List<String> statements=splitSql(sql);
        Map<String,Object> out=new LinkedHashMap<String,Object>();out.put("statementCount",statements.size());
        boolean allReadOnly=!statements.isEmpty();for(String statement:statements)if(!isReadOnly(statement)){allReadOnly=false;break;}
        out.put("allReadOnly",allReadOnly);return out;
    }
    private static Object runSql(SqliteDatabase db,String sql)throws SQLException{
        List<String> statements=splitSql(sql);if(statements.isEmpty())throw new IllegalArgumentException("SQL is empty");
        List<Object> results=new ArrayList<Object>();Map<String,Object> out=new LinkedHashMap<String,Object>();out.put("statementCount",statements.size());out.put("results",results);
        try(Connection c=db.openConnection()){
            for(int index=0;index<statements.size();index++){
                String statement=statements.get(index);Map<String,Object> item=new LinkedHashMap<String,Object>();item.put("type",firstWord(statement));
                try(Statement s=c.createStatement()){
                    s.setQueryTimeout(30);s.setMaxRows(SQL_MAX_ROWS+1);boolean hasResult=s.execute(statement);
                    if(hasResult){List<String> names=new ArrayList<String>();List<Object> rows=new ArrayList<Object>();boolean truncated=false;
                        try(ResultSet r=s.getResultSet()){ResultSetMetaData md=r.getMetaData();for(int i=1;i<=md.getColumnCount();i++)names.add(md.getColumnLabel(i));while(r.next()){if(rows.size()>=SQL_MAX_ROWS){truncated=true;break;}List<Object> row=new ArrayList<Object>();for(int i=1;i<=md.getColumnCount();i++)row.add(r.getObject(i));rows.add(row);}}
                        item.put("columns",names);item.put("rows",rows);item.put("truncated",truncated);
                    }else{int affected=s.getUpdateCount();if(affected>=0)item.put("affectedRows",affected);else item.put("message","Sentencia ejecutada.");}
                    results.add(item);
                }catch(SQLException e){out.put("error","Sentencia "+(index+1)+": "+(e.getMessage()==null?"Error SQL":e.getMessage()));out.put("failedStatement",index+1);out.put("success",false);return out;}
            }
        }
        out.put("success",true);return out;
    }
    private static List<String> splitSql(String sql){
        if(sql==null)throw new IllegalArgumentException("SQL is empty");List<String> out=new ArrayList<String>();int start=0;char quote=0;boolean lineComment=false,blockComment=false;
        for(int i=0;i<sql.length();i++){char ch=sql.charAt(i),next=i+1<sql.length()?sql.charAt(i+1):0;
            if(lineComment){if(ch=='\n'||ch=='\r')lineComment=false;continue;}
            if(blockComment){if(ch=='*'&&next=='/'){blockComment=false;i++;}continue;}
            if(quote!=0){if(ch==quote){if((quote=='\''||quote=='"'||quote==96)&&next==quote){i++;continue;}quote=0;}else if(quote=='['&&ch==']')quote=0;continue;}
            if(ch=='-'&&next=='-'){lineComment=true;i++;continue;}if(ch=='/'&&next=='*'){blockComment=true;i++;continue;}
            if(ch=='\''||ch=='"'||ch==96){quote=ch;continue;}if(ch=='['){quote='[';continue;}
            if(ch==';'){String part=sql.substring(start,i).trim();if(!part.isEmpty()&&!onlyComments(part))out.add(part);start=i+1;}
        }
        String tail=sql.substring(start).trim();if(!tail.isEmpty()&&!onlyComments(tail))out.add(tail);return out;
    }
    private static boolean onlyComments(String sql){int i=0;while(i<sql.length()){while(i<sql.length()&&Character.isWhitespace(sql.charAt(i)))i++;if(i>=sql.length())return true;if(i+1<sql.length()&&sql.charAt(i)=='-'&&sql.charAt(i+1)=='-'){i+=2;while(i<sql.length()&&sql.charAt(i)!='\n'&&sql.charAt(i)!='\r')i++;continue;}if(i+1<sql.length()&&sql.charAt(i)=='/'&&sql.charAt(i+1)=='*'){int end=sql.indexOf("*/",i+2);if(end<0)return true;i=end+2;continue;}return false;}return true;}
    /**
     * Reconoce operaciones de solo lectura para decidir si la consola necesita
     * confirmación. SELECT se analiza por separado; PRAGMA se limita a una
     * lista explícita de consultas de metadatos/estado que no modifican la BD.
     */
    private static boolean isReadOnly(String sql){
        return isSelect(sql)||isReadOnlyPragma(sql);
    }
    private static boolean isReadOnlyPragma(String sql){
        String value=stripLeadingComments(sql).trim();
        java.util.regex.Matcher matcher=java.util.regex.Pattern.compile(
                "(?is)^PRAGMA\\s+(?:[A-Za-z_][A-Za-z0-9_]*\\s*\\.\\s*)?([A-Za-z_][A-Za-z0-9_]*)\\s*(?:\\(\\s*(?:'[^']*(?:''[^']*)*'|\\\"[^\\\"]*(?:\\\"\\\"[^\\\"]*)*\\\"|[^)]*)\\s*\\))?$"
        ).matcher(value);
        if(!matcher.matches())return false;
        String name=matcher.group(1).toLowerCase(Locale.ROOT);
        return "table_info".equals(name)||"table_xinfo".equals(name)
                ||"index_info".equals(name)||"index_xinfo".equals(name)||"index_list".equals(name)
                ||"foreign_key_list".equals(name)||"foreign_key_check".equals(name)
                ||"database_list".equals(name)||"compile_options".equals(name)
                ||"collation_list".equals(name)||"function_list".equals(name)
                ||"module_list".equals(name)||"pragma_list".equals(name)
                ||"integrity_check".equals(name)||"quick_check".equals(name)
                ||"freelist_count".equals(name)||"page_count".equals(name)
                ||"page_size".equals(name)||"schema_version".equals(name)
                ||"user_version".equals(name)||"application_id".equals(name)
                ||"data_version".equals(name);
    }
    private static String stripLeadingComments(String sql){
        if(sql==null)return "";
        int index=0;
        while(index<sql.length()){
            while(index<sql.length()&&Character.isWhitespace(sql.charAt(index)))index++;
            if(index+1<sql.length()&&sql.charAt(index)=='-'&&sql.charAt(index+1)=='-'){
                index+=2;while(index<sql.length()&&sql.charAt(index)!='\n'&&sql.charAt(index)!='\r')index++;
                continue;
            }
            if(index+1<sql.length()&&sql.charAt(index)=='/'&&sql.charAt(index+1)=='*'){
                int end=sql.indexOf("*/",index+2);if(end<0)return "";index=end+2;continue;
            }
            break;
        }
        return sql.substring(index);
    }
    private static boolean isSelect(String sql){
        int depth=0;String lastMainKeyword=null;char quote=0;boolean lineComment=false,blockComment=false;
        for(int i=0;i<sql.length();){char ch=sql.charAt(i),next=i+1<sql.length()?sql.charAt(i+1):0;
            if(lineComment){if(ch=='\n'||ch=='\r')lineComment=false;i++;continue;}if(blockComment){if(ch=='*'&&next=='/'){blockComment=false;i+=2;}else i++;continue;}
            if(quote!=0){if(ch==quote){if((quote=='\''||quote=='"'||quote==96)&&next==quote){i+=2;continue;}quote=0;}else if(quote=='['&&ch==']')quote=0;i++;continue;}
            if(ch=='-'&&next=='-'){lineComment=true;i+=2;continue;}if(ch=='/'&&next=='*'){blockComment=true;i+=2;continue;}
            if(ch=='\''||ch=='"'||ch==96){quote=ch;i++;continue;}if(ch=='['){quote='[';i++;continue;}if(ch=='('){depth++;i++;continue;}if(ch==')'){depth=Math.max(0,depth-1);i++;continue;}
            if(Character.isLetter(ch)||ch=='_'){int start=i++;while(i<sql.length()&&(Character.isLetterOrDigit(sql.charAt(i))||sql.charAt(i)=='_'))i++;if(depth==0){String word=sql.substring(start,i).toUpperCase(Locale.ROOT);if("SELECT".equals(word)||"INSERT".equals(word)||"UPDATE".equals(word)||"DELETE".equals(word)||"REPLACE".equals(word))lastMainKeyword=word;}continue;}i++;
        }
        return "SELECT".equals(lastMainKeyword);
    }
    private static String firstWord(String s){if(s==null)return "unknown";String x=s.trim();int i=x.indexOf(' ');return (i<0?x:x.substring(0,i)).toUpperCase();}
    private static Map<String,Object> changed(String action,int n){Map<String,Object> m=new LinkedHashMap<String,Object>();m.put("message",action);m.put("affectedRows",n);return m;}
    private static Map<String,Object> error(String s){Map<String,Object> m=new LinkedHashMap<String,Object>();m.put("error",s==null?"Database error":s);return m;}
    private static void write(HttpServletResponse r,Object o)throws IOException{r.getWriter().write(json(o));}
    private static String json(Object v){
        if(v==null)return "null";if(v instanceof Number||v instanceof Boolean)return String.valueOf(v);
        if(v instanceof Map){StringBuilder b=new StringBuilder("{");boolean f=true;for(Object z:((Map<?,?>)v).entrySet()){Map.Entry<?,?> e=(Map.Entry<?,?>)z;if(!f)b.append(',');f=false;b.append(json(String.valueOf(e.getKey()))).append(':').append(json(e.getValue()));}return b.append('}').toString();}
        if(v instanceof Iterable){StringBuilder b=new StringBuilder("[");boolean f=true;for(Object x:(Iterable<?>)v){if(!f)b.append(',');f=false;b.append(json(x));}return b.append(']').toString();}
        String s=String.valueOf(v);StringBuilder b=new StringBuilder("\"");
        for(int i=0;i<s.length();i++){char c=s.charAt(i);switch(c){case '"':b.append("\\\"");break;case '\\':b.append("\\\\");break;case '\n':b.append("\\n");break;case '\r':b.append("\\r");break;case '\t':b.append("\\t");break;default:if(c<32)b.append(String.format("\\u%04x",(int)c));else b.append(c);}}
        return b.append('"').toString();
    }
}