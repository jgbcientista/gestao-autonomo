#!/usr/bin/env bash
# Rede Hyperledger Fabric do gestao-autonomo.
#
#   ./network.sh up         gera identidades (1ª vez), sobe orderer/peer/CouchDB, cria o canal e instala o chaincode
#   ./network.sh deployCC   (re)instala o chaincode auth-audit; cada execução avança a sequence da definição
#   ./network.sh status     mostra containers, canais e chaincode commitado
#   ./network.sh down       para os containers (ledger e identidades são mantidos)
#   ./network.sh destroy    APAGA ledger, CouchDB e identidades (pede confirmação)
#
# Tudo roda em containers (fabric-tools); não precisa de binários do Fabric no host.
# Material gerado fica em organizations/ e channel-artifacts/ (fora do git: contém chaves privadas).
set -euo pipefail
cd "$(dirname "$0")"

CHANNEL=mychannel
CC_NAME=auth-audit
CC_LABEL_PREFIX=auth-audit
CC_SRC=../chaincode/auth-audit
COMPOSE="docker compose -f docker-compose.yaml"

ORDERER_CA=/work/organizations/ordererOrganizations/example.com/tlsca/tlsca.example.com-cert.pem
ORDERER_TLS=/work/organizations/ordererOrganizations/example.com/orderers/orderer.example.com/tls
PEER_TLS_CA=/work/organizations/peerOrganizations/org1.example.com/peers/peer0.org1.example.com/tls/ca.crt
ADMIN_MSP=/work/organizations/peerOrganizations/org1.example.com/users/Admin@org1.example.com/msp

log() { printf '\n==> %s\n' "$*"; }

cli() {
  $COMPOSE --profile tools run --rm -T \
    -e FABRIC_CFG_PATH=/etc/hyperledger/fabric \
    -e CORE_PEER_TLS_ENABLED=true \
    -e CORE_PEER_LOCALMSPID=Org1MSP \
    -e CORE_PEER_TLS_ROOTCERT_FILE=$PEER_TLS_CA \
    -e CORE_PEER_MSPCONFIGPATH=$ADMIN_MSP \
    -e CORE_PEER_ADDRESS=peer0.org1.example.com:7051 \
    cli "$@"
}

ord_flags="-o orderer.example.com:7050 --ordererTLSHostnameOverride orderer.example.com --tls --cafile $ORDERER_CA"

ensure_env() {
  if [ ! -f .env ]; then
    log "Criando .env (credenciais do CouchDB)"
    umask 077
    {
      echo "COUCHDB_USER=admin"
      echo "COUCHDB_PASSWORD=$(openssl rand -hex 20)"
    } > .env
  fi
}

set_env() { # set_env CHAVE VALOR  (grava/atualiza no .env)
  if grep -q "^$1=" .env; then sed -i "s|^$1=.*|$1=$2|" .env; else echo "$1=$2" >> .env; fi
}

generate_crypto() {
  if [ -d organizations/peerOrganizations ]; then
    log "Identidades já existem (organizations/), mantendo"
    return
  fi
  log "Gerando identidades com cryptogen"
  cli cryptogen generate --config=/work/crypto-config.yaml --output=/work/organizations
}

create_channel() {
  if cli osnadmin channel list -o orderer.example.com:7053 --ca-file $ORDERER_CA \
       --client-cert $ORDERER_TLS/server.crt --client-key $ORDERER_TLS/server.key 2>/dev/null | grep -q "\"$CHANNEL\""; then
    log "Canal $CHANNEL já existe no orderer"
  else
    log "Gerando bloco gênese do canal $CHANNEL"
    mkdir -p channel-artifacts
    cli env FABRIC_CFG_PATH=/work configtxgen -profile ChannelUsingRaft \
      -outputBlock /work/channel-artifacts/$CHANNEL.block -channelID $CHANNEL
    log "Orderer entra no canal"
    cli osnadmin channel join --channelID $CHANNEL --config-block /work/channel-artifacts/$CHANNEL.block \
      -o orderer.example.com:7053 --ca-file $ORDERER_CA \
      --client-cert $ORDERER_TLS/server.crt --client-key $ORDERER_TLS/server.key
  fi

  if cli peer channel list 2>/dev/null | grep -qx "$CHANNEL"; then
    log "Peer já está no canal $CHANNEL"
  else
    log "Peer entra no canal $CHANNEL"
    local i
    for i in 1 2 3 4 5; do
      cli peer channel join -b /work/channel-artifacts/$CHANNEL.block && return
      sleep 3
    done
    echo "Falha ao colocar o peer no canal" >&2; exit 1
  fi
}

deploy_cc() {
  ensure_env
  local version seq label pkg pkg_id
  version=$(node_version)
  seq=$(( $(committed_sequence) + 1 ))
  label="${CC_LABEL_PREFIX}_${version}_${seq}"

  log "Empacotando $CC_NAME como serviço (label $label)"
  local tmp; tmp=$(mktemp -d)
  cat > "$tmp/connection.json" <<JSON
{ "address": "auth-audit-cc:9999", "dial_timeout": "10s", "tls_required": false }
JSON
  cat > "$tmp/metadata.json" <<JSON
{ "type": "ccaas", "label": "$label" }
JSON
  tar -C "$tmp" -czf "$tmp/code.tar.gz" connection.json
  mkdir -p channel-artifacts
  pkg=channel-artifacts/$label.tar.gz
  tar -C "$tmp" -czf "$pkg" metadata.json code.tar.gz
  rm -rf "$tmp"

  log "Instalando no peer"
  cli peer lifecycle chaincode install /work/$pkg || true
  pkg_id=$(cli peer lifecycle chaincode queryinstalled --output json \
    | python3 -c "import sys,json; d=json.load(sys.stdin); print(next(p['package_id'] for p in d.get('installed_chaincodes',[]) if p['label']=='$label'))")
  echo "Package ID: $pkg_id"

  log "Subindo o container do chaincode"
  set_env CHAINCODE_ID "$pkg_id"
  set_env CC_VERSION "$version"
  $COMPOSE --profile cc up -d --build auth-audit-cc

  log "Aprovando definição (versão $version, sequence $seq)"
  cli peer lifecycle chaincode approveformyorg $ord_flags --channelID $CHANNEL --name $CC_NAME \
    --version "$version" --package-id "$pkg_id" --sequence $seq

  log "Commit da definição no canal"
  cli peer lifecycle chaincode commit $ord_flags --channelID $CHANNEL --name $CC_NAME \
    --version "$version" --sequence $seq \
    --peerAddresses peer0.org1.example.com:7051 --tlsRootCertFiles $PEER_TLS_CA

  cli peer lifecycle chaincode querycommitted --channelID $CHANNEL --name $CC_NAME
  log "Teste: ping"
  local i
  for i in 1 2 3 4 5; do
    cli peer chaincode query -C $CHANNEL -n $CC_NAME -c '{"Args":["ping"]}' && return
    sleep 3
  done
  echo "Chaincode não respondeu ao ping" >&2; exit 1
}

node_version() {
  python3 -c "import json; print(json.load(open('$CC_SRC/package.json'))['version'])"
}

committed_sequence() {
  # Sem definição commitada o peer devolve erro: isso significa sequence 0, não falha do script.
  { cli peer lifecycle chaincode querycommitted --channelID $CHANNEL --name $CC_NAME --output json 2>/dev/null || true; } \
    | python3 -c "import sys,json
try: print(json.load(sys.stdin)['sequence'])
except Exception: print(0)"
}

up() {
  ensure_env
  generate_crypto
  log "Subindo orderer, CouchDB e peer"
  $COMPOSE up -d orderer.example.com couchdb0 peer0.org1.example.com
  sleep 5
  create_channel
  if [ "$(committed_sequence)" = "0" ]; then
    deploy_cc
  else
    log "Chaincode já commitado; garantindo o container dele no ar"
    $COMPOSE --profile cc up -d auth-audit-cc
  fi
  status
}

status() {
  $COMPOSE --profile cc ps
  cli peer channel list || true
  cli peer lifecycle chaincode querycommitted --channelID $CHANNEL || true
}

case "${1:-}" in
  up) up ;;
  deployCC) deploy_cc ;;
  status) status ;;
  down) $COMPOSE --profile cc down ;;
  destroy)
    read -r -p "Isto APAGA o ledger, o CouchDB e as identidades da rede. Digite 'apagar' para confirmar: " ok
    [ "$ok" = "apagar" ] || { echo "Cancelado."; exit 1; }
    $COMPOSE --profile cc down -v
    rm -rf organizations channel-artifacts
    sed -i '/^CHAINCODE_ID=/d;/^CC_VERSION=/d' .env 2>/dev/null || true
    ;;
  *) sed -n '2,10p' "$0"; exit 1 ;;
esac
