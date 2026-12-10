/*
 * Chaincode para Auditoria de Autenticação
 * Este chaincode gerencia eventos de autenticação na blockchain Hyperledger Fabric
 *
 * Regras que valem para todo chaincode Fabric e que este arquivo segue:
 * - Determinismo: nada de new Date() ou Math.random() em dados gravados ou devolvidos por
 *   transações; o tempo vem de ctx.stub.getTxTimestamp(), igual em todos os peers endossantes.
 * - Consultas ricas (CouchDB) sem "sort": o CouchDB recusa sort sem índice; a ordenação é feita aqui.
 */

'use strict';

const { Contract } = require('fabric-contract-api');

const DOC_AUTH = 'authEvent';
const DOC_CUSTOM = 'customEvent';

class AuthAuditContract extends Contract {

    constructor() {
        super('AuthAuditContract');
    }

    // Timestamp da transação (proposta), determinístico entre peers.
    _txTimestamp(ctx) {
        const ts = ctx.stub.getTxTimestamp();
        const seconds = typeof ts.seconds === 'object' && ts.seconds !== null && typeof ts.seconds.toNumber === 'function'
            ? ts.seconds.toNumber()
            : Number(ts.seconds);
        return new Date(seconds * 1000 + Math.floor((ts.nanos || 0) / 1e6)).toISOString();
    }

    // Inicializar o ledger
    async initLedger(ctx) {
        console.info('Inicializando chaincode de auditoria de autenticação');

        const initialEvent = {
            docType: DOC_AUTH,
            userId: 'system',
            userEmail: 'system@auth.com',
            eventType: 'SYSTEM_INIT',
            decision: 'ALLOWED',
            riskScore: 0.0,
            ipAddress: '127.0.0.1',
            location: 'System',
            dataHash: 'init_hash',
            timestamp: this._txTimestamp(ctx),
            txId: ctx.stub.getTxID()
        };

        await ctx.stub.putState('INIT_EVENT', Buffer.from(JSON.stringify(initialEvent)));
        console.info('Sistema inicializado com sucesso');
    }

    // Registrar evento de autenticação
    async registerAuthEvent(ctx, userId, userEmail, eventType, decision, riskScore, ipAddress, location, dataHash, timestamp) {
        const key = ctx.stub.getTxID();
        console.info(`Registrando evento de autenticação ${eventType} (usuário ${userId}) - TxID: ${key}`);

        const risco = parseFloat(riskScore);
        const authEvent = {
            docType: DOC_AUTH,
            userId: String(userId),
            userEmail: userEmail,
            eventType: eventType,
            decision: decision,
            riskScore: Number.isFinite(risco) ? risco : null,
            ipAddress: ipAddress,
            location: location,
            dataHash: dataHash,
            // Momento informado pela aplicação e momento da transação no ledger.
            timestamp: timestamp,
            ledgerTimestamp: this._txTimestamp(ctx),
            txId: key
        };

        await ctx.stub.putState(key, Buffer.from(JSON.stringify(authEvent)));

        ctx.stub.setEvent('AuthEventRegistered', Buffer.from(JSON.stringify({
            txId: key,
            userId: authEvent.userId,
            eventType: eventType,
            timestamp: timestamp
        })));

        return key;
    }

    // Consultar evento específico
    async queryAuthEvent(ctx, txId) {
        const eventBytes = await ctx.stub.getState(txId);
        if (!eventBytes || eventBytes.length === 0) {
            throw new Error(`Evento ${txId} não encontrado`);
        }
        return eventBytes.toString();
    }

    // Consultar histórico de um usuário (mais recente primeiro)
    async queryUserHistory(ctx, userId) {
        const query = { selector: { docType: DOC_AUTH, userId: String(userId) } };
        const results = await this._query(ctx, query);
        results.sort((a, b) => this._cmp(b.Record.timestamp, a.Record.timestamp));
        return JSON.stringify(results);
    }

    // Consultar transações por período (timestamps ISO-8601, comparação lexicográfica)
    async queryTransactionsByPeriod(ctx, startTime, endTime) {
        const query = {
            selector: {
                docType: DOC_AUTH,
                timestamp: { '$gte': startTime, '$lte': endTime }
            }
        };
        const results = await this._query(ctx, query);
        results.sort((a, b) => this._cmp(b.Record.timestamp, a.Record.timestamp));
        return JSON.stringify(results);
    }

    // Consultar transações de alto risco (maior risco primeiro)
    async queryHighRiskTransactions(ctx, minRiskScore) {
        const query = {
            selector: {
                docType: DOC_AUTH,
                riskScore: { '$gte': parseFloat(minRiskScore) }
            }
        };
        const results = await this._query(ctx, query);
        results.sort((a, b) => (b.Record.riskScore - a.Record.riskScore)
            || this._cmp(b.Record.timestamp, a.Record.timestamp));
        return JSON.stringify(results);
    }

    // Verificar se uma transação existe
    async verifyTransaction(ctx, txId) {
        const eventBytes = await ctx.stub.getState(txId);
        return (!!eventBytes && eventBytes.length > 0).toString();
    }

    // Registrar evento personalizado
    async registerCustomEvent(ctx, eventType, eventData, userId, timestamp) {
        const key = ctx.stub.getTxID();
        const customEvent = {
            docType: DOC_CUSTOM,
            eventType: eventType,
            eventData: eventData,
            userId: String(userId),
            timestamp: timestamp,
            ledgerTimestamp: this._txTimestamp(ctx),
            txId: key
        };

        await ctx.stub.putState(key, Buffer.from(JSON.stringify(customEvent)));

        ctx.stub.setEvent('CustomEventRegistered', Buffer.from(JSON.stringify({
            txId: key,
            eventType: eventType,
            userId: customEvent.userId,
            timestamp: timestamp
        })));

        return key;
    }

    // Ping para teste de conectividade
    async ping(ctx) {
        return 'pong';
    }

    // Obter informações do chaincode
    async getInfo(ctx) {
        return JSON.stringify({
            name: 'AuthAuditContract',
            version: '1.0.0',
            description: 'Chaincode para auditoria de eventos de autenticação',
            channel: ctx.stub.getChannelID(),
            mspId: ctx.clientIdentity.getMSPID()
        });
    }

    // Consulta com paginação (consulta CouchDB livre enviada pela aplicação)
    async queryWithPagination(ctx, queryString, pageSize, bookmark) {
        const { iterator, metadata } = await ctx.stub.getQueryResultWithPagination(
            queryString,
            parseInt(pageSize, 10),
            bookmark
        );

        const results = await this._getAllResults(iterator);

        return JSON.stringify({
            results: results,
            metadata: {
                recordsCount: metadata.fetchedRecordsCount,
                bookmark: metadata.bookmark
            }
        });
    }

    // Obter estatísticas gerais dos eventos de autenticação
    async getStatistics(ctx) {
        const query = {
            selector: { docType: DOC_AUTH },
            fields: ['eventType', 'decision', 'riskScore', 'timestamp']
        };
        const results = await this._query(ctx, query);

        const stats = {
            totalEvents: results.length,
            eventTypes: {},
            decisions: {},
            avgRiskScore: 0,
            computedAt: this._txTimestamp(ctx)
        };

        let totalRiskScore = 0;
        let validRiskScores = 0;

        results.forEach(result => {
            const record = result.Record;
            stats.eventTypes[record.eventType] = (stats.eventTypes[record.eventType] || 0) + 1;
            stats.decisions[record.decision] = (stats.decisions[record.decision] || 0) + 1;
            const risco = parseFloat(record.riskScore);
            if (Number.isFinite(risco)) {
                totalRiskScore += risco;
                validRiskScores++;
            }
        });

        if (validRiskScores > 0) {
            stats.avgRiskScore = totalRiskScore / validRiskScores;
        }

        return JSON.stringify(stats);
    }

    async _query(ctx, query) {
        const iterator = await ctx.stub.getQueryResult(JSON.stringify(query));
        return this._getAllResults(iterator);
    }

    _cmp(a, b) {
        return String(a || '').localeCompare(String(b || ''));
    }

    // Método auxiliar para processar resultados de consulta
    async _getAllResults(iterator) {
        const allResults = [];
        try {
            let res = await iterator.next();
            while (!res.done) {
                if (res.value && res.value.value && res.value.value.toString()) {
                    const jsonRes = { Key: res.value.key };
                    try {
                        jsonRes.Record = JSON.parse(res.value.value.toString('utf8'));
                    } catch (err) {
                        jsonRes.Record = res.value.value.toString('utf8');
                    }
                    allResults.push(jsonRes);
                }
                res = await iterator.next();
            }
        } finally {
            await iterator.close();
        }
        return allResults;
    }
}

module.exports = AuthAuditContract;
