package com.ruoyi.system.contract;

import java.math.BigInteger;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.fisco.bcos.sdk.abi.FunctionReturnDecoder;
import org.fisco.bcos.sdk.abi.TypeReference;
import org.fisco.bcos.sdk.abi.datatypes.Address;
import org.fisco.bcos.sdk.abi.datatypes.Bool;
import org.fisco.bcos.sdk.abi.datatypes.Function;
import org.fisco.bcos.sdk.abi.datatypes.Type;
import org.fisco.bcos.sdk.abi.datatypes.Utf8String;
import org.fisco.bcos.sdk.abi.datatypes.generated.Bytes32;
import org.fisco.bcos.sdk.abi.datatypes.generated.Uint256;
import org.fisco.bcos.sdk.abi.datatypes.generated.tuples.generated.Tuple1;
import org.fisco.bcos.sdk.abi.datatypes.generated.tuples.generated.Tuple5;
import org.fisco.bcos.sdk.abi.datatypes.generated.tuples.generated.Tuple8;
import org.fisco.bcos.sdk.client.Client;
import org.fisco.bcos.sdk.contract.Contract;
import org.fisco.bcos.sdk.crypto.CryptoSuite;
import org.fisco.bcos.sdk.crypto.keypair.CryptoKeyPair;
import org.fisco.bcos.sdk.model.CryptoType;
import org.fisco.bcos.sdk.model.TransactionReceipt;
import org.fisco.bcos.sdk.model.callback.TransactionCallback;
import org.fisco.bcos.sdk.transaction.model.exception.ContractException;

/**
 * T3 最小 Java wrapper（手写，面向 store/get/has）。
 * BINARY 为空：本项目按地址加载已部署合约（load），不走 deploy。
 */
@SuppressWarnings("unchecked")
public class MedicalEvidence extends Contract {

    public static final String[] BINARY_ARRAY = {""};
    public static final String BINARY = String.join("", BINARY_ARRAY);
    public static final String[] SM_BINARY_ARRAY = {""};
    public static final String SM_BINARY = String.join("", SM_BINARY_ARRAY);
    public static final String[] ABI_ARRAY = {
        "[{\"constant\":false,\"inputs\":[{\"name\":\"recordId\",\"type\":\"uint256\"},{\"name\":\"versionNo\",\"type\":\"uint256\"},{\"name\":\"contentHash\",\"type\":\"string\"},{\"name\":\"doctorSignature\",\"type\":\"string\"},{\"name\":\"signerPubKey\",\"type\":\"string\"}],\"name\":\"storeEvidence\",\"outputs\":[{\"name\":\"\",\"type\":\"bytes32\"}],\"payable\":false,\"stateMutability\":\"nonpayable\",\"type\":\"function\"}," +
        "{\"constant\":true,\"inputs\":[{\"name\":\"recordId\",\"type\":\"uint256\"},{\"name\":\"versionNo\",\"type\":\"uint256\"},{\"name\":\"contentHash\",\"type\":\"string\"}],\"name\":\"getEvidence\",\"outputs\":[{\"name\":\"\",\"type\":\"uint256\"},{\"name\":\"\",\"type\":\"uint256\"},{\"name\":\"\",\"type\":\"string\"},{\"name\":\"\",\"type\":\"string\"},{\"name\":\"\",\"type\":\"string\"},{\"name\":\"\",\"type\":\"address\"},{\"name\":\"\",\"type\":\"uint256\"},{\"name\":\"\",\"type\":\"bool\"}],\"payable\":false,\"stateMutability\":\"view\",\"type\":\"function\"}," +
        "{\"constant\":true,\"inputs\":[{\"name\":\"recordId\",\"type\":\"uint256\"},{\"name\":\"versionNo\",\"type\":\"uint256\"},{\"name\":\"contentHash\",\"type\":\"string\"}],\"name\":\"hasEvidence\",\"outputs\":[{\"name\":\"\",\"type\":\"bool\"}],\"payable\":false,\"stateMutability\":\"view\",\"type\":\"function\"}," +
        "{\"constant\":true,\"inputs\":[{\"name\":\"recordId\",\"type\":\"uint256\"},{\"name\":\"versionNo\",\"type\":\"uint256\"},{\"name\":\"contentHash\",\"type\":\"string\"}],\"name\":\"evidenceKey\",\"outputs\":[{\"name\":\"\",\"type\":\"bytes32\"}],\"payable\":false,\"stateMutability\":\"pure\",\"type\":\"function\"}," +
        "{\"anonymous\":false,\"inputs\":[{\"indexed\":true,\"name\":\"key\",\"type\":\"bytes32\"},{\"indexed\":true,\"name\":\"recordId\",\"type\":\"uint256\"},{\"indexed\":true,\"name\":\"versionNo\",\"type\":\"uint256\"},{\"indexed\":false,\"name\":\"contentHash\",\"type\":\"string\"},{\"indexed\":false,\"name\":\"submitter\",\"type\":\"address\"}],\"name\":\"EvidenceStored\",\"type\":\"event\"}]"
    };
    public static final String ABI = String.join("", ABI_ARRAY);

    public static final String FUNC_STOREEVIDENCE = "storeEvidence";
    public static final String FUNC_GETEVIDENCE = "getEvidence";
    public static final String FUNC_HASEVIDENCE = "hasEvidence";
    public static final String FUNC_EVIDENCEKEY = "evidenceKey";

    protected MedicalEvidence(String contractAddress, Client client, CryptoKeyPair credential) {
        super(getBinary(client.getCryptoSuite()), contractAddress, client, credential);
    }

    public static String getBinary(CryptoSuite cryptoSuite) {
        return (cryptoSuite.getCryptoTypeConfig() == CryptoType.ECDSA_TYPE ? BINARY : SM_BINARY);
    }

    public static String getABI() {
        return ABI;
    }

    public TransactionReceipt storeEvidence(BigInteger recordId, BigInteger versionNo, String contentHash,
                                            String doctorSignature, String signerPubKey) {
        final Function function = new Function(
                FUNC_STOREEVIDENCE,
                Arrays.<Type>asList(new Uint256(recordId), new Uint256(versionNo), new Utf8String(contentHash),
                        new Utf8String(doctorSignature), new Utf8String(signerPubKey)),
                Collections.<TypeReference<?>>emptyList());
        return executeTransaction(function);
    }

    public byte[] storeEvidence(BigInteger recordId, BigInteger versionNo, String contentHash,
                                String doctorSignature, String signerPubKey, TransactionCallback callback) {
        final Function function = new Function(
                FUNC_STOREEVIDENCE,
                Arrays.<Type>asList(new Uint256(recordId), new Uint256(versionNo), new Utf8String(contentHash),
                        new Utf8String(doctorSignature), new Utf8String(signerPubKey)),
                Collections.<TypeReference<?>>emptyList());
        return asyncExecuteTransaction(function, callback);
    }

    public String getSignedTransactionForStoreEvidence(BigInteger recordId, BigInteger versionNo, String contentHash,
                                                       String doctorSignature, String signerPubKey) {
        final Function function = new Function(
                FUNC_STOREEVIDENCE,
                Arrays.<Type>asList(new Uint256(recordId), new Uint256(versionNo), new Utf8String(contentHash),
                        new Utf8String(doctorSignature), new Utf8String(signerPubKey)),
                Collections.<TypeReference<?>>emptyList());
        return createSignedTransaction(function);
    }

    public Tuple5<BigInteger, BigInteger, String, String, String> getStoreEvidenceInput(TransactionReceipt transactionReceipt) {
        String data = transactionReceipt.getInput().substring(10);
        final Function function = new Function(FUNC_STOREEVIDENCE,
                Arrays.<Type>asList(),
                Arrays.<TypeReference<?>>asList(new TypeReference<Uint256>() {}, new TypeReference<Uint256>() {},
                        new TypeReference<Utf8String>() {}, new TypeReference<Utf8String>() {}, new TypeReference<Utf8String>() {}));
        List<Type> results = FunctionReturnDecoder.decode(data, function.getOutputParameters());
        return new Tuple5<BigInteger, BigInteger, String, String, String>(
                (BigInteger) results.get(0).getValue(),
                (BigInteger) results.get(1).getValue(),
                (String) results.get(2).getValue(),
                (String) results.get(3).getValue(),
                (String) results.get(4).getValue());
    }

    public Tuple1<byte[]> getStoreEvidenceOutput(TransactionReceipt transactionReceipt) {
        String data = transactionReceipt.getOutput();
        final Function function = new Function(FUNC_STOREEVIDENCE,
                Arrays.<Type>asList(),
                Arrays.<TypeReference<?>>asList(new TypeReference<Bytes32>() {}));
        List<Type> results = FunctionReturnDecoder.decode(data, function.getOutputParameters());
        return new Tuple1<byte[]>((byte[]) results.get(0).getValue());
    }

    public Tuple8<BigInteger, BigInteger, String, String, String, String, BigInteger, Boolean> getEvidence(
            BigInteger recordId, BigInteger versionNo, String contentHash) throws ContractException {
        final Function function = new Function(FUNC_GETEVIDENCE,
                Arrays.<Type>asList(new Uint256(recordId), new Uint256(versionNo), new Utf8String(contentHash)),
                Arrays.<TypeReference<?>>asList(new TypeReference<Uint256>() {}, new TypeReference<Uint256>() {},
                        new TypeReference<Utf8String>() {}, new TypeReference<Utf8String>() {},
                        new TypeReference<Utf8String>() {}, new TypeReference<Address>() {},
                        new TypeReference<Uint256>() {}, new TypeReference<Bool>() {}));
        List<Type> results = executeCallWithMultipleValueReturn(function);
        return new Tuple8<BigInteger, BigInteger, String, String, String, String, BigInteger, Boolean>(
                (BigInteger) results.get(0).getValue(),
                (BigInteger) results.get(1).getValue(),
                (String) results.get(2).getValue(),
                (String) results.get(3).getValue(),
                (String) results.get(4).getValue(),
                (String) results.get(5).getValue(),
                (BigInteger) results.get(6).getValue(),
                (Boolean) results.get(7).getValue());
    }

    public Boolean hasEvidence(BigInteger recordId, BigInteger versionNo, String contentHash) throws ContractException {
        final Function function = new Function(FUNC_HASEVIDENCE,
                Arrays.<Type>asList(new Uint256(recordId), new Uint256(versionNo), new Utf8String(contentHash)),
                Arrays.<TypeReference<?>>asList(new TypeReference<Bool>() {}));
        return executeCallWithSingleValueReturn(function, Boolean.class);
    }

    public static MedicalEvidence load(String contractAddress, Client client, CryptoKeyPair credential) {
        return new MedicalEvidence(contractAddress, client, credential);
    }

    public static MedicalEvidence deploy(Client client, CryptoKeyPair credential) throws ContractException {
        return deploy(MedicalEvidence.class, client, credential, getBinary(client.getCryptoSuite()), "");
    }
}
