const {hmac}=require("@noble/hashes/hmac");
const {sha256}=require("@noble/hashes/sha256");

exports.subtle={
    async importKey(format, bytes, algorithm, extractable, usages) {
        if(format!=="raw"||algorithm.name!=="HMAC"||algorithm.hash!=="SHA-256"
            ||extractable!==false||usages.length!==1||usages[0]!=="sign")
            throw Error("Unsupported SSH key MAC parameters");
        return new Uint8Array(bytes);
    },
    async sign(algorithm,key,data) {
        if(algorithm!=="HMAC")throw Error("Unsupported SSH key MAC algorithm");
        return hmac(sha256,key,data).buffer;
    }
};
