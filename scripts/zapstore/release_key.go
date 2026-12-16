// Lets Zapstore's publisher, zsp, sign an app's claim with the release key on a GitHub machine.
//
// A claim ties the app's signing certificate to a Nostr key. zsp normally asks for it in a wizard or
// gets it from a separate signer program, and neither works in a workflow. zapstore.yml copies this
// file into zsp's source before building it.
//
//	CLAIM_KEYSTORE  the key file
//	CLAIM_ALIAS     the key's name inside it
//	CLAIM_NPUB      the Nostr key to name, the same one that signs the listing
//	CLAIM_TEST      when set, make and check a claim, then stop without sending anything
//
// The passwords are KEYSTORE_PASSWORD and KEYSTORE_KEY_PASSWORD, which zsp reads itself.
package main

import (
	"context"
	"crypto"
	"crypto/x509"
	"encoding/base64"
	"encoding/hex"
	"errors"
	"fmt"
	"os"
	"strings"
	"time"

	"github.com/nbd-wtf/go-nostr/nip19"
	"github.com/zapstore/zsp/v2"
	"github.com/zapstore/zsp/v2/internal/identity"
)

type releaseKey struct {
	private     crypto.PrivateKey
	certificate *x509.Certificate
	nostrKey    string
}

// releaseKeySigner is called by zsp once it has read the listing and fetched the APK.
func releaseKeySigner() zsp.ProofSigner {
	nostrKey, err := readNostrKey(strings.TrimSpace(os.Getenv("CLAIM_NPUB")))
	stopOn(err)
	private, certificate, err := loadIdentityMaterial(proofOptions{
		Keystore:       os.Getenv("CLAIM_KEYSTORE"),
		KeyAlias:       os.Getenv("CLAIM_ALIAS"),
		NonInteractive: true,
	})
	stopOn(err)
	key := releaseKey{private, certificate, nostrKey}
	if os.Getenv("CLAIM_TEST") != "" {
		now := time.Now().Unix()
		_, err := key.SignProof(context.Background(), now, now+identity.DefaultExpiryUnix)
		stopOn(err)
		fmt.Println("The listing was read, the APK was fetched and a claim was signed and checked. Nothing was sent.")
		fmt.Println("Certificate:", identity.ComputeCertHash(certificate))
		os.Exit(0)
	}
	return key
}

// SignProof signs the claim, and refuses to hand over one that its own certificate doesn't confirm.
func (key releaseKey) SignProof(_ context.Context, from, until int64) (zsp.ProofSignature, error) {
	signature, err := identity.SignProofMessage(key.private, key.nostrKey, from, until)
	if err != nil {
		return zsp.ProofSignature{}, err
	}
	hash := identity.ComputeCertHash(key.certificate)
	checked := identity.VerifyIdentityProofWithCert(&identity.IdentityProof{
		CertHash:  hash,
		Signature: base64.StdEncoding.EncodeToString(signature),
		CreatedAt: from,
		Expiry:    until,
	}, nil, key.nostrKey, key.certificate)
	if !checked.Valid || !checked.CertHashMatch {
		return zsp.ProofSignature{}, fmt.Errorf("the claim doesn't match the certificate: %v", checked.Error)
	}
	return zsp.ProofSignature{PublicKey: key.nostrKey, CertificateHash: hash, Signature: signature}, nil
}

// readNostrKey accepts "npub1…" or the same key as 64 hexadecimal characters.
func readNostrKey(text string) (string, error) {
	if kind, value, err := nip19.Decode(text); err == nil && kind == "npub" {
		return value.(string), nil
	}
	if raw, err := hex.DecodeString(text); err == nil && len(raw) == 32 {
		return hex.EncodeToString(raw), nil
	}
	return "", errors.New("that isn't an npub")
}

func stopOn(err error) {
	if err != nil {
		fmt.Fprintln(os.Stderr, "::error title=Zapstore claim::"+err.Error())
		os.Exit(1)
	}
}
