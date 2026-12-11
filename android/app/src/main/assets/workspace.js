'use strict';

Object.assign(english, {
    'Resultado visible': 'Visible result',
    'Archivo SQL': 'SQL file',
    'Ir a página': 'Go to page',
    'Escribe un número de página válido.': 'Enter a valid page number.',
    'Importar / restaurar SQL': 'Import / restore SQL',
    'La restauración de este archivo requiere una conexión MySQL o MariaDB.':
        'Restoring this file requires a MySQL or MariaDB connection.'
});

function releaseDocument(file) {
    if (file.handle) rpc('file.release', {handle:file.handle}, true).catch(report);
}

async function openSqlDocument() {
    const file = await rpc('file.open', {previewSql:true});
    if (file.pages) return showLargeSql(file);
    newTab(file.text, file.name);
}

async function showLargeSql(file) {
    let retained = true;
    let page = 0;
    let loading = false;
    sheet('Archivo SQL',
        '<p class="muted">'+h(file.name)+' · '+h(t('Solo lectura'))+' · '+h((file.bytes/1048576).toFixed(1))+' MiB</p>'+
        '<div class="toolbar">'+button('file-prev','Anterior')+button('file-next','Siguiente')+
        '<input id="file-page" type="number" min="1" max="'+file.pages+'" value="1" aria-label="'+h(t('Ir a página'))+'">'+
        button('file-go','Ir a página')+'</div>'+
        '<small id="file-status" aria-live="polite"></small><pre id="file-preview" class="sql-code"></pre>',
        [{id:'file-restore',label:'Importar / restaurar SQL',icon:'upload',run:async()=>{
            if (!requireConnection()) return;
            if (!['MYSQL','MARIADB'].includes(S.profile?.type)) {
                toast(t('La restauración de este archivo requiere una conexión MySQL o MariaDB.'));
                return;
            }
            const review = await rpc('restore.review', {handle:file.handle});
            if (!preview.isConnected) return;
            retained = false;
            renderRestore(file, review);
        }}],
        () => { if (retained) releaseDocument(file); });
    const preview = $('#file-preview');
    const input = $('#file-page');
    const previous = $('#file-prev'), next = $('#file-next'), go = $('#file-go');
    const status = $('#file-status');
    function navigation() {
        previous.disabled = loading || page <= 0;
        next.disabled = loading || page >= file.pages - 1;
        go.disabled = loading;
    }
    async function load(index) {
        if (loading || !preview.isConnected) return;
        if (!Number.isInteger(index) || index < 0 || index >= file.pages) {
            status.textContent = t('Escribe un número de página válido.');
            return;
        }
        loading = true;
        navigation();
        try {
            const result = await rpc('file.page', {handle:file.handle,page:index});
            if (!preview.isConnected) return;
            page = index;
            input.value = page + 1;
            preview.textContent = result.text;
            preview.scrollTop = 0;
            status.textContent = (page + 1)+' / '+file.pages+' · '+(result.start + 1)+'–'+result.end+' bytes';
        } finally {
            loading = false;
            navigation();
        }
    }
    on(previous,'click',()=>load(page-1));
    on(next,'click',()=>load(page+1));
    on(go,'click',()=>load(Number(input.value)-1));
    await load(0);
}

function visibleResultIndices(q) {
    const {rows} = q.result;
    const filter = (q.filter||'').toLowerCase();
    const indices = rows.map((_,index)=>index).filter(index=>
        !filter || rows[index].some(value=>String(value==null?'NULL':value).toLowerCase().includes(filter)));
    if (q.sort) {
        const {column,direction} = q.sort;
        indices.sort((a,b)=>String(rows[a][column]??'').localeCompare(String(rows[b][column]??''),
            undefined,{numeric:true})*direction);
    }
    return indices;
}

function resultValue(q, row, column) {
    const staged = q.changes?.[row]?.values;
    return staged && Object.prototype.hasOwnProperty.call(staged,column)
        ? staged[column] : q.result.rows[row][column];
}

function showResultSnapshot(q) {
    const columns = q.result.columns;
    const rows = visibleResultIndices(q).slice(0,q.visible||100);
    sheet('Resultado visible',
        '<p class="muted">'+rows.length+' '+h(t('filas'))+' · '+h(t('Solo lectura'))+'</p>'+
        '<div class="table-scroll"><table><thead><tr>'+columns.map(column=>'<th>'+h(column)+'</th>').join('')+
        '</tr></thead><tbody>'+rows.map(row=>'<tr>'+columns.map((_,column)=>{
            const value = resultValue(q,row,column);
            return '<td>'+h(value===null?'(NULL)':value&&value.defaultValue?'(DEFAULT)':value)+'</td>';
        }).join('')+'</tr>').join('')+'</tbody></table></div>');
}
